-- -----------------------------------------------------------------------------
-- V21 · 修正 V19 的存量订单回填口径：只回填已终态订单
-- -----------------------------------------------------------------------------
-- 背景（ADR-0025）：
--   V19 给「V19 之前创建、service_type='ESCORT' 且 service_sku_id IS NULL」的**全部**订单
--   回填了 service_sku_id = 1（ESCORT）。但 ESCORT 的 required_nodes 是
--   DEPART,ARRIVE,IN_CONSULT,LEAVE,FINISH（5 个），而一期旧口径只校验 ARRIVE + FINISH。
--
--   于是一笔在途订单在部署瞬间被「追溯收紧了合同」：必填集从 2 个扩到 5 个。
--   而打卡顺序不可回退，意味着已经错过 DEPART / IN_CONSULT 的在途单**永远补不齐**，
--   完结时会一直撞 ORDER_CHECKIN_REQUIRED(3012) 而卡死。
--
-- 修正：
--   service_sku_id 只回填**已终态订单**（COMPLETED / REVIEWED / CANCELLED）——
--   这些订单不再走完结校验，回填只影响历史统计口径，安全。
--   在途订单保留 NULL，完结校验走 ServiceSkuTerms 的兜底口径（到院 + 完成），
--   等价于「不追溯改变进行中订单的合同」。
--
-- 为什么不改 V19 而是新开 V21：
--   V19 已合并进 main 并在环境上执行过，Flyway `validate-on-migrate: true` 会校验
--   checksum；改动已执行脚本会导致下次启动迁移直接失败（见 docs/agents/database.md）。
--   所以这里先把 V19 对**在途单**做的回填退回去，再按新口径重做。
--
-- 新订单不受影响：OrderCreateDTO#serviceSkuId 是 @NotNull，一定带 SKU。
-- -----------------------------------------------------------------------------

-- -----------------------------------------------------------------------------
-- 一、把 V19 误回填的**在途**订单退回 NULL
-- -----------------------------------------------------------------------------
-- 精确边界：`service_sku_id` 这一列由 V19 新建，所以 V19 执行之前创建的行，其值只可能
-- 来自 V19 的回填。取 flyway_schema_history 里 V19 的 installed_on 作为分界，
-- 避免误伤「V19 之后新建、本来就该持有 ESCORT 的在途单」。
--
-- 不用「缺少 IN_CONSULT/LEAVE 打卡」之类的启发式判据：V19 之后新建的在途 ESCORT 单
-- 同样可能还没打这些节点，那样会被误退成 NULL 而逃掉 5 节点校验。
SET @v19_installed_on = (
    SELECT `installed_on` FROM `flyway_schema_history`
     WHERE `version` = '19' AND `success` = 1
     LIMIT 1
);

UPDATE `companion_order`
   SET `service_sku_id` = NULL
 WHERE `service_sku_id` = 1
   AND `status` NOT IN ('COMPLETED', 'REVIEWED', 'CANCELLED')
   AND `create_time` < @v19_installed_on;

-- 兜底：若历史上查不到 V19 记录（例如手工 repair 过的库），不做退回 ——
-- 上面那条 UPDATE 的 `create_time < NULL` 恒为 NULL，即 0 行受影响，
-- 恰好就是「无法判定就不动数据」的安全行为。

-- -----------------------------------------------------------------------------
-- 二、按新口径重做回填：只给已终态订单补 SKU
-- -----------------------------------------------------------------------------
UPDATE `companion_order`
   SET `service_sku_id` = 1
 WHERE `service_type` = 'ESCORT'
   AND `service_sku_id` IS NULL
   AND `status` IN ('COMPLETED', 'REVIEWED', 'CANCELLED');
