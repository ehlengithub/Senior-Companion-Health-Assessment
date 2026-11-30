-- =============================================================================
-- V19 · 服务 SKU 商品化（ADR-0025）
--
-- 目标：把「标准陪诊 + 两档定价」升级为可配置的服务商品（SKU），并把
--       「完结前必须打哪些卡」「打卡距离阈值」「是否必填医院/科室」从代码常量
--       收进数据，使「代取报告 / 代取药 / 代送资料」这类代办服务能独立下单。
--
-- 一、新建 `service_sku`（真源：价格 + 履约规则）
-- 二、`companion_order` 加 `service_sku_id` / `service_type`（下单快照）
-- 三、`companion_order.department` / `hospital` 放宽为可空
--     （代办类没有科室；`DELIVER_DOC` 没有医院）
-- 四、6 条 SKU 种子；停用 `sys_dict.SERVICE_TYPE` 三条旧项
-- 五、存量订单 `service_type` 全量回填 `ESCORT`
--
-- 三条口径（改动前先读）：
--   1. **价格是快照**：`fee` 在下单事务内由 `base_price + (夜间/周末 ? off_hours_extra : 0)`
--      算出并落库。管理员日后调价不影响历史订单 —— 账单是承诺，不是现值。
--   2. **必填节点集不是白名单**：`required_nodes` 只用于「完结前齐备校验」，
--      6 个打卡节点仍然都能打，`ExecutionServiceImpl` 的「不回退」规则不变。
--   3. **`service_sku` 不加 `deleted`**：停用统一走 `status`。SKU 一旦被历史订单引用
--      就不能被逻辑删除（`service_sku_id` 会指向一条查不到的行），
--      两列并存会让「停用」与「删除」变成两个入口。
--
-- 为什么不复用 `sys_dict.SERVICE_TYPE`：
--      字典表只能装「码 + 标签 + 一个附加值」，装不下 8 个属性
--      （基础价 / 加价 / 时长 / 必填节点 / 两个必填开关 / 距离阈值 / 排序）。
--      硬塞进 `dict_value` 等于把结构化问题降级成字符串解析（ADR-0009 已拒绝过同类做法）。
--      旧三行不删，只停用 —— 它们已被 V2 种下且 V2 已冻结，
--      同时**必须**改 `backend/sql/tools/gen_seed.py` 的字面量清单，
--      否则任何人重跑生成器都会把停用状态抹回去。
--
-- 回滚（仓库无独立 rollback 目录，按本文件头部注释手工执行）：
--   ALTER TABLE `companion_order`
--     DROP INDEX `idx_service_sku`,
--     DROP COLUMN `service_sku_id`,
--     DROP COLUMN `service_type`,
--     MODIFY COLUMN `hospital` VARCHAR(100) NOT NULL COMMENT '医院名称',
--     MODIFY COLUMN `department` VARCHAR(50) NOT NULL COMMENT '就诊科室';
--   UPDATE `sys_dict` SET `status` = 1 WHERE `dict_type` = 'SERVICE_TYPE';
--   DROP TABLE IF EXISTS `service_sku`;
--
-- 回滚必须先确认没有代办类订单（`service_type <> 'ESCORT'`），
-- 否则会把 `department` / `hospital` 的 NULL 值写回 NOT NULL 列而失败。
--
-- @since ADR-0025
-- =============================================================================

SET NAMES utf8mb4;

-- -----------------------------------------------------------------------------
-- 一、service_sku —— 服务商品（价格与履约规则的唯一真源）
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `service_sku` (
  `id`                          BIGINT        NOT NULL AUTO_INCREMENT COMMENT 'SKU ID',
  `sku_code`                    VARCHAR(32)   NOT NULL                COMMENT 'SKU 编码，大写英文，如 ESCORT / PICKUP_MEDICINE',
  `name`                        VARCHAR(50)   NOT NULL                COMMENT '展示名，如「代取药」',
  `base_price`                  DECIMAL(10,2) NOT NULL                COMMENT '基础价（元），工作日夜间的计价基数',
  `off_hours_extra`             DECIMAL(10,2) NOT NULL DEFAULT 0.00   COMMENT '夜间或周末加价（元）；代办类为 0.00，即不加价',
  `duration_minutes`            INT           NOT NULL DEFAULT 0      COMMENT '参考时长（分钟），仅展示，不参与计价',
  `required_nodes`              VARCHAR(100)  NOT NULL                COMMENT '完结前必须齐备的打卡节点，逗号分隔，如 DEPART,ARRIVE,FINISH；不禁止多打',
  `requires_department`         TINYINT       NOT NULL DEFAULT 0      COMMENT '下单是否必填科室：0-否（代办类）1-是',
  `requires_hospital`           TINYINT       NOT NULL DEFAULT 1      COMMENT '下单是否必填医院：0-否（仅代送资料）1-是',
  `checkin_max_distance_meters` INT           NOT NULL DEFAULT 2000   COMMENT '打卡允许偏离服务地址的最大距离（米）；代办类放宽到 5000',
  `status`                      TINYINT       NOT NULL DEFAULT 1      COMMENT '状态：0-停用 1-启用（停用即下架，不删行）',
  `sort_no`                     INT           NOT NULL DEFAULT 0      COMMENT '展示排序号，越小越靠前',
  `create_time`                 DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time`                 DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sku_code` (`sku_code`),
  KEY `idx_status_sort` (`status`, `sort_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='服务商品 SKU（价格与履约规则真源，ADR-0025）';


-- -----------------------------------------------------------------------------
-- 二、companion_order —— 加两个快照列 + 索引
-- -----------------------------------------------------------------------------
-- `service_type` 冗余存 code 而不是只存外键：外键会随 SKU 停用/改码而失去意义，
-- 而订单上「这一单当时是什么服务」必须永远答得出来。
ALTER TABLE `companion_order`
  ADD COLUMN `service_sku_id` BIGINT      DEFAULT NULL COMMENT '下单时的服务商品 SKU ID（ADR-0025）' AFTER `elder_id`,
  ADD COLUMN `service_type`   VARCHAR(20) NOT NULL DEFAULT 'ESCORT' COMMENT '服务类型快照（SKU 编码），如 ESCORT / PICKUP_MEDICINE；下单后不随 SKU 调价改变' AFTER `service_sku_id`;

ALTER TABLE `companion_order`
  ADD KEY `idx_service_sku` (`service_sku_id`);


-- -----------------------------------------------------------------------------
-- 三、放宽 department / hospital 为可空
-- -----------------------------------------------------------------------------
-- 代办类（代取报告 / 代取药 / 代送资料）没有「就诊科室」这一说；
-- `DELIVER_DOC`（代送资料）也没有医院。若继续 NOT NULL，家属只能瞎填一个假值，
-- 库里就会攒下「代取药的科室是心血管内科」这种没人能解释的数据。
--
-- ⚠️ 必填性**上移到应用层按 SKU 判定**（`requires_department` / `requires_hospital`），
--    库级只保证「可以为空」，不保证「该有就有」。这是有意的取舍：
--    一个能表达两种服务的列，比两个各能表达一种服务的列更容易维护。
ALTER TABLE `companion_order`
  MODIFY COLUMN `hospital`   VARCHAR(100) DEFAULT NULL COMMENT '医院名称；代办类中的「代送资料」可为空（ADR-0025）',
  MODIFY COLUMN `department` VARCHAR(50)  DEFAULT NULL COMMENT '就诊科室；代办类为空（ADR-0025 起可空，必填性由 SKU 的 requires_department 判定）';


-- -----------------------------------------------------------------------------
-- 四、SKU 种子数据（6 条，与 docs/api/03-order.md §二·补二 逐行一致）
-- -----------------------------------------------------------------------------
-- 计价口径：fee = base_price + (夜间或周末 ? off_hours_extra : 0)
--   陪诊类保留原有的「夜间/周末 +30」；代办类是跑腿服务，不加价。
-- required_nodes 取该服务「正常流程下必须发生的动作」：
--   陪诊类 = 出发 → 到院 → 就诊中 →(全程还要离院)→ 完成；代办类 = 出发 → 到达 → 完成。
--
-- ⚠️ **「取药」不在任何 SKU 的必填集里**，这不是遗漏：
--   CheckinNode 的 Javadoc 明写「取药可跳过（如本次不需要取药）」。
--   把 TAKE_MEDICINE 列进必填，会让「大夫没开药」的陪诊单永远完结不了 ——
--   而「必填集」的语义是「这些节点必须有记录」，不是「必须逼陪诊员去药房走一趟」。
--   多打仍然有效（必填集不是白名单），只是不打卡也能完结。
INSERT INTO `service_sku`
  (`id`, `sku_code`, `name`, `base_price`, `off_hours_extra`, `duration_minutes`,
   `required_nodes`, `requires_department`, `requires_hospital`, `checkin_max_distance_meters`, `status`, `sort_no`)
VALUES
  (1, 'ESCORT',          '全程陪诊', 128.00, 30.00, 240, 'DEPART,ARRIVE,IN_CONSULT,LEAVE,FINISH',                1, 1, 2000, 1, 1),
  (2, 'HALF',            '半程陪同',  98.00, 30.00, 120, 'DEPART,ARRIVE,IN_CONSULT,FINISH',                      1, 1, 2000, 1, 2),
  (3, 'SHORT',           '短时陪诊',  78.00, 30.00, 120, 'DEPART,ARRIVE,IN_CONSULT,FINISH',                      1, 1, 2000, 1, 3),
  (4, 'PICKUP_REPORT',   '代取报告',  68.00,  0.00,  90, 'DEPART,ARRIVE,FINISH',                                 0, 1, 5000, 1, 4),
  (5, 'PICKUP_MEDICINE', '代取药',    88.00,  0.00,  90, 'DEPART,ARRIVE,FINISH',                                 0, 1, 5000, 1, 5),
  (6, 'DELIVER_DOC',     '代送资料',  58.00,  0.00,  60, 'DEPART,ARRIVE,FINISH',                                 0, 0, 5000, 1, 6);


-- -----------------------------------------------------------------------------
-- 五、停用 sys_dict.SERVICE_TYPE 的三条旧字典项
-- -----------------------------------------------------------------------------
-- 它们从 V2 起就存在，但全库没有一行代码读过（`grep -rn SERVICE_TYPE backend/src/main`
-- 只命中 `SysDict` 的 Javadoc）。继续留着「启用」状态 = 库里同时有两套服务类型真源。
-- 不删除：已有数据可能引用 dict_code，且逻辑删除/物理删除都会让审计时更难解释。
-- `GUIDE 院内引导` 并入 `HALF 半程陪同` 的语义，不再单开 SKU。
--
-- ⚠️ 必须同时改 `backend/sql/tools/gen_seed.py` 的字面量清单（同一个文件里生成 V2），
--    否则任何人重跑生成器都会把 `status` 重置回 1。
UPDATE `sys_dict`
   SET `status` = 0,
       `remark` = 'ADR-0025：服务类型已迁至 service_sku 表，本行仅作历史保留'
 WHERE `dict_type` = 'SERVICE_TYPE';


-- -----------------------------------------------------------------------------
-- 六、存量订单回填（有事实依据，不是猜测）
-- -----------------------------------------------------------------------------
-- 一期只有「标准陪诊」一种服务，因此 V19 之前创建的每一张订单在事实上都是全程陪诊。
-- 不回填留下 NULL 的话，`resolveFee` / 打卡校验 / 完结校验都得再写一条兜底分支，
-- 而兜底分支写多了最终没人敢删（同样的取舍见 V17 的区域码回填）。
UPDATE `companion_order`
   SET `service_type` = 'ESCORT',
       `service_sku_id` = 1
 WHERE `service_type` = 'ESCORT'
   AND `service_sku_id` IS NULL;
