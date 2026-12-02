-- =============================================================================
-- V20 · 常用陪诊员收藏（family_elder_favorite_companion）
--
-- 目标：让家属能为「某位老人」收藏 / 指定常用陪诊员，并让匹配引擎的第六维
--       `affinity`（熟识度）有真实数据源 —— 把「这位师傅上次陪过我爸」沉淀成排序信号，
--       而不是每次下单都从零撮合。
--
-- 一、新建 `family_elder_favorite_companion`
-- 二、不加种子数据（收藏是用户行为，伪造种子只会让「服务过本老人 N 单」变成假话）
--
-- 三条口径（改动前先读）：
--
--   1. **关系的一极是老人，不是家属。**
--      唯一键是 (family_id, elder_id, companion_id)，不是 (family_id, companion_id)。
--      需求原文「历史服务过**本老人**」已经把老人当成关系的一端：按家属维度存，
--      会让「给妈妈指定的师傅」同时出现在爸爸的候选推荐里 —— 那是错的。
--
--   2. **这张表没有 `deleted` 列，取消收藏 = 物理 DELETE。**
--      理由三条，缺一不可（判据见 docs/agents/database.md §5.1 的三问）：
--        · 取消收藏后**必须能立刻重新收藏**（业务需求，不是误操作）；
--        · 带 `deleted` 且唯一键只含三列 → 删后同键插不进去（约束比业务更长寿）；
--        · 把 `deleted` 塞进唯一键 → 约束失去约束力（deleted=1 的行可无限重复），
--          而读取路径全靠过滤，重复行会污染「按业务键取一条」的查询。
--      收藏是**用户偏好**，不是审计数据 —— 审计诉求在订单与资金上，不在「谁收藏了谁」。
--      同先例：`service_sku`（ADR-0025，同样刻意不继承 BaseEntity、没有 deleted）。
--
--   3. **「服务过本老人几单」不落表，每次现算 `companion_order`。**
--      落表就是第二份真源，必然与订单表漂移。ADR-0016 的区域码解析器
--      为同一个理由拒绝复制词表 —— 这条纪律在这里同样适用。
--      本表只存**人做出的决定**（指定 / 收藏）。
--
-- 回滚：DROP TABLE IF EXISTS `family_elder_favorite_companion`;
--
-- ⚠️ 回滚前先确认「没有依赖本表的排序口径正在被引用」：
--   新代码删掉 `AffinityMatchRule` 之后，匹配引擎会回到五维，
--   而 `MatchingProperties` 的六权重之和校验会拦住只删表的半吊子状态 —— 先回代码，再回库。
--
-- @since V3.9
-- =============================================================================

SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS `family_elder_favorite_companion` (
  `id`           BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
  `family_id`    BIGINT      NOT NULL                COMMENT '操作家属的用户 ID（谁收藏的；一个老人当前只允许一位绑定家属）',
  `elder_id`     BIGINT      NOT NULL                COMMENT '老人档案 ID（关系的一极：同一家属可给不同老人收藏不同名单）',
  `companion_id` BIGINT      NOT NULL                COMMENT '陪诊员用户 ID（不是 companion_profile 主键）',
  `level`        VARCHAR(16) NOT NULL DEFAULT 'FAVORITE'
                                                     COMMENT '关系等级：PRIMARY-指定为专属 / FAVORITE-收藏为常用。一位老人至多一位 PRIMARY，由应用层在同一事务内保证（MySQL 无部分唯一索引）',
  `create_time`  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '收藏时间（名单按它升序：先收藏的在前）',
  `update_time`  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间（改等级时刷新）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_family_elder_companion` (`family_id`, `elder_id`, `companion_id`),
  KEY `idx_elder_level` (`elder_id`, `level`),
  KEY `idx_elder_companion` (`elder_id`, `companion_id`),
  CONSTRAINT `ck_family_elder_favorite_companion_level` CHECK (`level` IN ('PRIMARY', 'FAVORITE'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
  COMMENT='家属为某老人收藏 / 指定的常用陪诊员（V3.9 · affinity 维度数据源）';


-- -----------------------------------------------------------------------------
-- 为什么 CHECK 只加在 `level` 上，不给「一位老人至多一位 PRIMARY」加强制
-- -----------------------------------------------------------------------------
-- `level` 是「被代码按枚举分支处理的状态列」，符合 docs/agents/database.md §5.2
-- 的加 CHECK 判据（枚举列 + 先加常量类、再加 CHECK、最后改文档）。
--
-- 而「至多一位 PRIMARY」**表达不了**：MySQL 没有部分唯一索引，
-- 写成 UNIQUE(elder_id, level) 会连 FAVORITE 也一起限制成每人一条 —— 那会把
-- 「一位老人收藏 5 位常用」这条产品口径直接砸掉。
-- 所以唯一性由 `FavoriteCompanionServiceImpl#add` 在同一事务内保证：
--   先 UPDATE 该老人名下所有 PRIMARY 为 FAVORITE，再写目标行，
--   靠 InnoDB 行锁把并发的两次「设专属」串行化。
-- 这是**有意的取舍**而非遗漏，已登记为 ADR-0026 的已知限制。
