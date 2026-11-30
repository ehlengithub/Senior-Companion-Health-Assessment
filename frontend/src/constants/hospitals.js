/**
 * 医院与科室常量 —— **这是一份「临时镜像」，不是真源**（最终复盘 FE-02）。
 *
 * ⚠️ **真源是数据库 `sys_dict`**（`dict_type = 'HOSPITAL' | 'DEPARTMENT'`，见 `backend/sql/V2__seed_data.sql`，
 *    当前 10 家医院 / 15 个科室，`dict_code` 与本文件的 `code` 一一对应）。
 *    后端一期**没有**暴露字典查询接口（无 `SysDictController`），而 `OrderCreateDTO`
 *    收的是自由文本（`hospital` / `department` / `address`），所以清单只能暂时落在前端。
 *
 * ⚠️ **这是一份「双实现」，改一处必须改另一处**（这就是本条被记成 P1 的原因）：
 *    运营改了 `sys_dict` 或改了服务费规则，**页面上的选项与报价不会跟着变**，
 *    用户看到的是旧价、旧医院，而账单按新规则记 —— 两边都没报错，只是对不上。
 *
 *    改价 / 加医院的**检查清单**（两条全部过一遍，缺一条就会不一致）：
 *      ① `backend/sql/V2__seed_data.sql` 的 `sys_dict`（HOSPITAL / DEPARTMENT）
 *      ② 本文件的 `HOSPITALS` / `DEPARTMENTS`
 *
 *    ✅ **价格已不在本文件里**（ADR-0025）：服务费由后端 `service_sku` 表 + 报价接口
 *    `GET /api/order/quote` 给出，SKU 列表也不走本文件（`GET /api/order/skus`）。
 *    旧的双实现之一（`FEE_BASE` / `estimateFee`）已删除 —— 6 个 SKU × 两个时段之后，
 *    人肉维持一致性已经完全不可接受。
 *
 *    剩下这份「医院 / 科室镜像」的彻底解法：加一个字典查询端点（医院 / 科室同源返回），
 *    前端改异步取，本文件随之删除。在那之前，上面这两条就是唯一防线 —— 不要靠记忆。
 *
 * ⚠️ **坐标是必填项，不是装饰**（这是联调时最容易踩的坑）：
 *    `OrderCreateDTO` 的 `longitude` / `latitude` 若不传，订单坐标会被写成 NULL，
 *    而 M5 打卡的距离校验是 `GeoUtil.distanceMeters(打卡点, 订单坐标)` ——
 *    订单坐标为 NULL 时该计算返回 null，**校验被静默跳过**。
 *    结果是「打卡坐标超出阈值 → 4001」这条验收标准在任何真实订单上都永远不可能触发，
 *    看似实现了、实际是死代码。所以这里的每个医院都带坐标，下单时一并提交。
 *
 *    坐标为海口市区的**近似演示值**（精度到约百米级），仅用于距离校验，
 *    不作为导航用途（一期已明确砍掉地图导航）。
 */

/** 医院列表，`code` 与 sys_dict.dict_code 对齐 */
export const HOSPITALS = [
  {
    code: 'H01',
    name: '海南省人民医院',
    level: '三甲',
    address: '海口市秀英区秀华路19号',
    longitude: '110.294000',
    latitude: '20.018000'
  },
  {
    code: 'H02',
    name: '海南医学院第一附属医院',
    level: '三甲',
    address: '海口市龙华区龙华路31号',
    longitude: '110.331000',
    latitude: '20.032000'
  },
  {
    code: 'H03',
    name: '海南医学院第二附属医院',
    level: '三甲',
    address: '海口市龙华区椰海大道368号',
    longitude: '110.319000',
    latitude: '19.995000'
  },
  {
    code: 'H04',
    name: '海口市人民医院',
    level: '三甲',
    address: '海口市美兰区人民大道43号',
    longitude: '110.356000',
    latitude: '20.046000'
  },
  {
    code: 'H05',
    name: '海南省中医院',
    level: '三甲',
    address: '海口市美兰区和平北路47号',
    longitude: '110.354000',
    latitude: '20.039000'
  },
  {
    code: 'H06',
    name: '海口市中医医院',
    level: '三甲',
    address: '海口市琼山区文庄路59号',
    longitude: '110.364000',
    latitude: '19.993000'
  },
  {
    code: 'H07',
    name: '海南省妇幼保健院',
    level: '三甲',
    address: '海口市龙华区龙昆南路15号',
    longitude: '110.331000',
    latitude: '20.009000'
  },
  {
    code: 'H08',
    name: '海南省肿瘤医院',
    level: '三甲',
    address: '海口市秀英区长滨西四街6号',
    longitude: '110.283000',
    latitude: '20.006000'
  },
  {
    code: 'H09',
    name: '海口市第三人民医院',
    level: '二甲',
    address: '海口市琼山区建国路79号',
    longitude: '110.358000',
    latitude: '19.990000'
  },
  {
    code: 'H10',
    name: '联勤保障部队第九二八医院',
    level: '三甲',
    address: '海口市龙华区龙昆南路100号',
    longitude: '110.322000',
    latitude: '20.025000'
  }
]

/** 科室列表，`code` 与 sys_dict.dict_code 对齐 */
export const DEPARTMENTS = [
  '心血管内科',
  '神经内科',
  '内分泌科',
  '呼吸内科',
  '消化内科',
  '骨科',
  '眼科',
  '耳鼻喉科',
  '皮肤科',
  '泌尿外科',
  '康复医学科',
  '中医科',
  '老年病科',
  '肿瘤内科',
  '肾内科'
]

/**
 * ⚠️ 这里**刻意不再有任何价格常量**（ADR-0025）。
 *
 * 一期曾有一份 `FEE_BASE` / `FEE_OFF_HOURS_EXTRA` / `estimateFee` 的「后端镜像」，
 * 文件注释当时就把这条记成 P1：「一致靠人肉维持」。
 * 6 个服务 SKU × 两个时段之后，镜像漂移的后果从「一个数字不对」变成
 * 「六套价格各自漂移」，因此整套删除，改为：
 *
 *   · 服务类型与基础价：`GET /api/order/skus`（`api/order.js` 的 `listServiceSku`）
 *   · 下单前报价：`GET /api/order/quote`（`quoteOrder`，与下单共用同一口径）
 *   · 下单时不传 `fee`，由后端按订单所属 SKU 计算并**快照**进订单
 *
 * 详见 [ADR-0025](../../../docs/adr/0025-service-sku-packaging.md)。
 */
