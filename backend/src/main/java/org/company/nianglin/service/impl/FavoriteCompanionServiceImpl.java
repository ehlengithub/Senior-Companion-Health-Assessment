package org.company.nianglin.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.company.nianglin.common.ResultCode;
import org.company.nianglin.config.MatchingProperties;
import org.company.nianglin.constant.AccountStatus;
import org.company.nianglin.constant.AuditStatus;
import org.company.nianglin.constant.FavoriteLevel;
import org.company.nianglin.dto.FavoriteCompanionDTO;
import org.company.nianglin.entity.CompanionProfile;
import org.company.nianglin.entity.FamilyElderFavoriteCompanion;
import org.company.nianglin.entity.SysUser;
import org.company.nianglin.exception.BusinessException;
import org.company.nianglin.mapper.CompanionProfileMapper;
import org.company.nianglin.mapper.FamilyElderFavoriteCompanionMapper;
import org.company.nianglin.mapper.MatchingMapper;
import org.company.nianglin.mapper.SysUserMapper;
import org.company.nianglin.security.SecurityUtils;
import org.company.nianglin.service.ElderService;
import org.company.nianglin.service.FavoriteCompanionService;
import org.company.nianglin.vo.FavoriteCompanionVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 常用陪诊员收藏实现（V3.9）。
 *
 * <h3>判定顺序（固定，改动前先读 {@code docs/api/02-elder-family.md} §14.2）</h3>
 *
 * <pre>
 * ① 归属校验                  → 2001 / 2006
 * ② 陪诊员存在且资质通过       → 2007
 * ③ 是否已在名单（在则跳过上限判断）
 * ④ 上限判断                  → 2014
 * ⑤ 降级上一位 PRIMARY + 写入
 * </pre>
 *
 * <p>「是否已在名单」必须排在「上限」之前：否则「把一位老顾客从常用升为专属」
 * 会因为名单正好满了而被拒，而这条路径根本不会增加任何一行。</p>
 *
 * <h3>为什么「一位老人至多一位 PRIMARY」在应用层用 UPDATE 保证</h3>
 *
 * <p>MySQL 没有部分唯一索引。写成 {@code UNIQUE(elder_id, level)} 会连
 * {@code FAVORITE} 也限制成每人一条 —— 那会砸掉「一位老人可收藏 5 位常用」的
 * 产品口径。所以先 {@code UPDATE ... SET level='FAVORITE' WHERE elder_id=? AND level='PRIMARY'}，
 * 再写目标行，靠 InnoDB 行锁把并发的两次「设专属」串行化。</p>
 *
 * <h3>读路径为什么一次只查两次库</h3>
 *
 * <p>名单最多 {@code favorite-max-per-elder}（默认 5）行，这里固定用
 * 「收藏行 1 次 + 档案/账号/历史单数各 1 次批量查」—— 不做 N+1。</p>
 *
 * @author 银龄伴诊团队
 * @since V3.9
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FavoriteCompanionServiceImpl implements FavoriteCompanionService {

    private final FamilyElderFavoriteCompanionMapper favoriteMapper;
    private final CompanionProfileMapper companionProfileMapper;
    private final SysUserMapper sysUserMapper;
    /** 复用它的「服务过本老人几单」查询，不在这里重写一份口径 */
    private final MatchingMapper matchingMapper;
    private final ElderService elderService;
    private final MatchingProperties matchingProperties;

    /* ================================================================== */
    /* 1 · 名单查询                                                        */
    /* ================================================================== */

    @Override
    public List<FavoriteCompanionVO> list(Long elderId) {
        // 归属先行：角色注解只回答「你是不是家属」，回答不了「这老人是不是你家的」
        elderService.requireAccessible(elderId);
        Long familyId = SecurityUtils.currentUserId();
        return buildList(familyId, elderId);
    }

    /* ================================================================== */
    /* 2 · 收藏 / 指定                                                     */
    /* ================================================================== */

    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<FavoriteCompanionVO> add(Long elderId, FavoriteCompanionDTO dto) {
        elderService.requireAccessible(elderId);
        Long familyId = SecurityUtils.currentUserId();

        FavoriteLevel level = parseLevel(dto.getLevel());
        Long companionId = dto.getCompanionId();
        requireApprovedCompanion(companionId);

        FamilyElderFavoriteCompanion existing = findRow(familyId, elderId, companionId);

        // ③④ 只有在「新增一行」时才判上限：已收藏的人改等级不会让名单变长
        if (existing == null) {
            long count = favoriteMapper.selectCount(
                    Wrappers.<FamilyElderFavoriteCompanion>lambdaQuery()
                            .eq(FamilyElderFavoriteCompanion::getFamilyId, familyId)
                            .eq(FamilyElderFavoriteCompanion::getElderId, elderId));
            int max = matchingProperties.getFavoriteMaxPerElder();
            if (count >= max) {
                throw new BusinessException(ResultCode.FAVORITE_COMPANION_LIMIT,
                        "每位老人最多收藏 " + max + " 位常用陪诊员，请先取消其中一位");
            }
        }

        // ⑤ 设专属时先把**其他**专属降级为收藏 —— 由用户「改成收藏」，不是「被删掉」。
        //
        // ⚠️ 必须排除目标自己：早先的版本无条件把该老人名下所有 PRIMARY 都降为
        // FAVORITE，而下面「等级真的变了才写」用的是**降级前**的快照判等，
        // 于是「已是 PRIMARY 再 POST PRIMARY」会被降成 FAVORITE 且不回写 ——
        // 幂等重试把一个专属关系降级了。排除目标后这条路径不存在。
        if (level == FavoriteLevel.PRIMARY) {
            demoteOtherPrimary(familyId, elderId, companionId);
        }

        if (existing == null) {
            FamilyElderFavoriteCompanion row = new FamilyElderFavoriteCompanion();
            row.setFamilyId(familyId);
            row.setElderId(elderId);
            row.setCompanionId(companionId);
            row.setLevel(level.name());
            favoriteMapper.insert(row);
        } else if (!level.name().equals(existing.getLevel())) {
            // 只在等级真的变了才写库：幂等重试不该产生一次无意义的 UPDATE
            FamilyElderFavoriteCompanion patch = new FamilyElderFavoriteCompanion();
            patch.setId(existing.getId());
            patch.setLevel(level.name());
            favoriteMapper.updateById(patch);
        }

        log.info("常用陪诊员已保存 | familyId={} | elderId={} | companionId={} | level={}",
                familyId, elderId, companionId, level);
        return buildList(familyId, elderId);
    }

    /* ================================================================== */
    /* 3 · 取消收藏                                                        */
    /* ================================================================== */

    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<FavoriteCompanionVO> remove(Long elderId, Long companionId) {
        elderService.requireAccessible(elderId);
        Long familyId = SecurityUtils.currentUserId();

        // 幂等：不存在也返回成功 —— 「移出名单」对不在名单里的人本来就是成功。
        // 物理删除（表上没有 deleted 列），所以取消后可以立刻重新收藏。
        int deleted = favoriteMapper.delete(Wrappers.<FamilyElderFavoriteCompanion>lambdaQuery()
                .eq(FamilyElderFavoriteCompanion::getFamilyId, familyId)
                .eq(FamilyElderFavoriteCompanion::getElderId, elderId)
                .eq(FamilyElderFavoriteCompanion::getCompanionId, companionId));

        // 刻意不把某位 FAVORITE 提升为 PRIMARY：系统不替用户决定「谁顶上」。
        // 取消专用后该老人处于「无专属」状态，由家属自己决定下一位。
        log.info("常用陪诊员已取消 | familyId={} | elderId={} | companionId={} | deletedRows={}",
                familyId, elderId, companionId, deleted);
        return buildList(familyId, elderId);
    }

    /* ================================================================== */
    /* 组装                                                                */
    /* ================================================================== */

    /**
     * 组装名单。
     *
     * <p>固定 4 次查询，与收藏条数无关：收藏行 → 档案 → 账号状态 → 本老人历史单数。</p>
     */
    private List<FavoriteCompanionVO> buildList(Long familyId, Long elderId) {
        List<FamilyElderFavoriteCompanion> rows = favoriteMapper.selectList(
                Wrappers.<FamilyElderFavoriteCompanion>lambdaQuery()
                        .eq(FamilyElderFavoriteCompanion::getFamilyId, familyId)
                        .eq(FamilyElderFavoriteCompanion::getElderId, elderId));
        if (rows == null || rows.isEmpty()) {
            return new ArrayList<>();
        }

        List<Long> companionIds = new ArrayList<>();
        for (FamilyElderFavoriteCompanion row : rows) {
            companionIds.add(row.getCompanionId());
        }

        Map<Long, CompanionProfile> profileBy = loadProfiles(companionIds);
        Map<Long, String> accountStatusBy = loadAccountStatus(companionIds);
        Map<Long, Integer> servedBy = loadServedCounts(elderId, companionIds);

        LocalDate today = LocalDate.now();
        List<FavoriteCompanionVO> list = new ArrayList<>();
        for (FamilyElderFavoriteCompanion row : rows) {
            CompanionProfile profile = profileBy.get(row.getCompanionId());
            if (profile == null) {
                // 档案被物理删除（不应发生，但读路径不该因一行脏数据整页失败）
                log.warn("收藏行指向的陪诊员档案不存在，已跳过 | companionId={}", row.getCompanionId());
                continue;
            }
            list.add(FavoriteCompanionVO.of(profile, FavoriteLevel.of(row.getLevel()),
                    servedBy.getOrDefault(row.getCompanionId(), 0),
                    accountStatusBy.get(row.getCompanionId()), today));
        }

        // 排序：PRIMARY 在前，再按收藏时间升序（先收藏的在前）
        Map<Long, FamilyElderFavoriteCompanion> rowBy = new HashMap<>();
        for (FamilyElderFavoriteCompanion row : rows) {
            rowBy.put(row.getCompanionId(), row);
        }
        list.sort(Comparator
                .comparingInt((FavoriteCompanionVO vo) ->
                        FavoriteLevel.PRIMARY.name().equals(vo.getLevel()) ? 0 : 1)
                .thenComparing(vo -> {
                    FamilyElderFavoriteCompanion row = rowBy.get(vo.getCompanionId());
                    return row == null ? null : row.getCreateTime();
                }, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(FavoriteCompanionVO::getCompanionId));
        return list;
    }

    private Map<Long, CompanionProfile> loadProfiles(List<Long> companionIds) {
        Map<Long, CompanionProfile> map = new HashMap<>();
        List<CompanionProfile> profiles = companionProfileMapper.selectList(
                Wrappers.<CompanionProfile>lambdaQuery()
                        .in(CompanionProfile::getUserId, companionIds));
        for (CompanionProfile profile : profiles) {
            map.put(profile.getUserId(), profile);
        }
        return map;
    }

    private Map<Long, String> loadAccountStatus(List<Long> companionIds) {
        Map<Long, String> map = new HashMap<>();
        List<SysUser> users = sysUserMapper.selectList(
                Wrappers.<SysUser>lambdaQuery().in(SysUser::getId, companionIds));
        for (SysUser user : users) {
            // 缺省按正常处理：状态列为 null 只可能是尚未回填的快照，
            // 把它当成「已停用」会让一条读不到的字段变成一次误报。
            map.put(user.getId(), user.getStatus() == null
                    ? AccountStatus.NORMAL : user.getStatus());
        }
        return map;
    }

    /**
     * 服务过本老人的单数。
     *
     * <p>口径直接复用 {@code MatchingMapper#selectElderOrderCounts}（已完成 / 已评价，
     * 排除 {@code arbitrate_flag = 1}），不在这里重写一份 ——
     * 两处各写一份必然漂移，而那正是 ADR-0026 决策 3 反对的「第二份真源」：
     * 名单上写「服务过 3 单」、候选卡上却算 2 单，家属和运营都会当场发现。</p>
     */
    private Map<Long, Integer> loadServedCounts(Long elderId, List<Long> companionIds) {
        Map<Long, Integer> map = new HashMap<>();
        if (elderId == null || companionIds.isEmpty()) {
            return map;
        }
        for (Map<String, Object> row :
                matchingMapper.selectElderOrderCounts(List.of(elderId), companionIds)) {
            Long companionId = longOf(row.get("companionId"));
            Integer cnt = intOf(row.get("cnt"));
            if (companionId == null || cnt == null) {
                continue;
            }
            map.put(companionId, cnt);
        }
        return map;
    }

    /* ================================================================== */
    /* 校验与工具                                                          */
    /* ================================================================== */

    /** 等级字面量解析：不传默认收藏；非法值 400（消息里列出全部合法取值） */
    private FavoriteLevel parseLevel(String raw) {
        if (raw == null || raw.isBlank()) {
            return FavoriteLevel.FAVORITE;
        }
        FavoriteLevel level = FavoriteLevel.of(raw.trim());
        if (level == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "level 只能是 PRIMARY 或 FAVORITE");
        }
        return level;
    }

    /**
     * 目标必须是一个存在且资质通过的陪诊员。
     *
     * <p>不做「资质未过就拒绝收藏」以外的判断：休息中 / 健康证过期 / 账号停用
     * 都<b>允许收藏</b>（它们是临时状态，收藏行照常保留并在列表里灰显）——
     * 只有「根本不是陪诊员」与「资质未过」才拒绝，与
     * {@code AdminService#reassign} 的 2007 / 2003 口径一致。</p>
     */
    private void requireApprovedCompanion(Long companionId) {
        CompanionProfile profile = companionProfileMapper.selectOne(
                Wrappers.<CompanionProfile>lambdaQuery()
                        .eq(CompanionProfile::getUserId, companionId));
        if (profile == null) {
            throw new BusinessException(ResultCode.COMPANION_NOT_FOUND);
        }
        if (AuditStatus.of(profile.getAuditStatus()) != AuditStatus.APPROVED) {
            throw new BusinessException(ResultCode.COMPANION_NOT_AUDITED,
                    "该陪诊员资质尚未通过审核，暂时无法收藏");
        }
    }

    private FamilyElderFavoriteCompanion findRow(Long familyId, Long elderId, Long companionId) {
        return favoriteMapper.selectOne(Wrappers.<FamilyElderFavoriteCompanion>lambdaQuery()
                .eq(FamilyElderFavoriteCompanion::getFamilyId, familyId)
                .eq(FamilyElderFavoriteCompanion::getElderId, elderId)
                .eq(FamilyElderFavoriteCompanion::getCompanionId, companionId));
    }

    /** 由查询行转 Long（与 MatchingServiceImpl 同写的 lenient 解析） */
    private static Long longOf(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer intOf(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 把该老人名下所有 {@code PRIMARY} 降级为 {@code FAVORITE}，**目标行除外**。
     *
     * <p>用条件 {@code UPDATE} 而不是「先查出来再逐条改」：一次语句配合
     * InnoDB 行锁就能保证并发两次「设专属」不会同时成功 ——
     * 后到的那次会把先到的降级，最终仍只有一位专属。</p>
     *
     * <p>{@code excludeCompanionId} 不能省：把目标自己降级后再拿**降级前**的快照
     * 判「等级未变」，会让目标留在 FAVORITE（幂等重试把专属降级了）。</p>
     */
    private void demoteOtherPrimary(Long familyId, Long elderId, Long excludeCompanionId) {
        favoriteMapper.update(null, Wrappers.<FamilyElderFavoriteCompanion>lambdaUpdate()
                .set(FamilyElderFavoriteCompanion::getLevel, FavoriteLevel.FAVORITE.name())
                .eq(FamilyElderFavoriteCompanion::getFamilyId, familyId)
                .eq(FamilyElderFavoriteCompanion::getElderId, elderId)
                .eq(FamilyElderFavoriteCompanion::getLevel, FavoriteLevel.PRIMARY.name())
                .ne(FamilyElderFavoriteCompanion::getCompanionId, excludeCompanionId));
    }
}
