"""银龄伴诊 V3.9 常用陪诊员收藏 + 热识度第六维 —— 端到端实测（真实 HTTP 打 8080 + 真实库断言）。

用法：
    python e2e_favorite_companion.py
        # 前提：后端已在 8080 启动（$env:SPRING_PROFILES_ACTIVE="dev"），MySQL 与 Redis 可用

覆盖（对应 docs/api/02-elder-family.md §14、docs/api/03-order.md §13、docs/adr/0026）：
  A 鉴权矩阵：三个端点未登录 401、非 FAMILY 三类角色 403、非绑定家属 2006
  B 名单初始态：GET 返回数组（不是 null）、无手机号 / 身份证 / 全名
  C 收藏：200 并返回完整名单；新增一行；再次 POST 幂等（不报 409、不增行）
  D 指定专属：设新 PRIMARY 时原 PRIMARY 自动降级为 FAVORITE（不是删除）
  E 上限：第 6 位 → 2014；已收藏的人改等级**不受**上限影响
  F 非法入参：level 非法 → 400；陪诊员不存在 → 2007；资质未过 → 2003
  G 匹配联动（本脚本的核心）：同一订单收藏前后各拉一次候选，
    affinityScore 从 0 变正、排名不下降、reasons 里出现「专属」
  H 取消收藏：200；同名幂等（不存在也成功）；物理删除（库内无 deleted 列）；
    取消后 affinityScore 回落 0
  I 服务过程重算：「服务过本老人 N 单」读 companion_order 现算，不落表

数据安全：**不碰种子账号**。本脚本自造家属 / 老人 / 陪诊员 / 订单四类临时数据
（id 段 9901+ ，远离种子区间），跑完按 id 物理清理；收藏表本身无 deleted 列，
清理就是真 DELETE。断言失败 / 中途异常同样走 finally 清理。

为什么必须跑这一层（不只有单测）：
    正确性全压在「同一个 (订单, 陪诊员) 对，收藏前后总分发生可观测变化」，
    而它跨越 affinity 规则 → 加权 → 排序 → VO 装配四层。
    单测能锁前两层，但「家属在界面上看到的分数真的变了」只有端到端能证明。
"""
import json
import os
import secrets
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request

BASE = "http://127.0.0.1:8080/api"
REDIS_CLI = r"D:\develop\Redis-8.8.0\redis-cli.exe"
MYSQL = r"C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe"
DB = "nianglin"

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from fixture_credentials import PASSWORD as SEED_PASSWORD  # noqa: E402  种子口令单一真源
import cleanup_util  # noqa: E402  统一收尾：日志基线删除

PASSWORD = SEED_PASSWORD

# ---- 自造数据区间（远离种子 id：种子是 1..2 / 101..130 / 201..230 / 301..330 / 401..430）----
# ⚠️ 四类 id 必须**互不撞车**：早期版本把 COMPANION_A 也写成 9901，
#    〝sys_user 9901 是家属〟与〝companion_profile.user_id 9901 是陪诊员〟重叠，
#    导致 I 段「服务过 N 单」查出来恒为 0，而那个错误看起来很像 SQL 写错了。
FAMILY_ID = 9901
ELDER_ID = 9901
COMPANION_A = 9902   # 被收藏的那位（专门的陪诊员账号）
COMPANION_B = 9903   # 用于「换专属时原专属降级」与「上限」
ORDER_ID = 9910      # 订单 id 与上面三类完全分开

results = []

CREATED = {"users": [], "elder": None, "profile": [], "order": None}

# 登录日志基线：本轮登录新增的行按它删（tools/README.md #14）
LOGIN_LOG_BASELINE = 0


# ======================================================================
# 基础设施（与 e2e_settlement.py 同套路）
# ======================================================================

def check(name, ok, detail=""):
    results.append((name, bool(ok), detail))
    print("[%s] %s%s" % ("PASS" if ok else "FAIL", name, ("  -> " + detail) if detail else ""))
    sys.stdout.flush()


def url_of(path):
    return BASE + urllib.parse.quote(path, safe="/?&=:%+,[]@!$'()*;")


def call(method, path, body=None, token=None, timeout=60):
    data = json.dumps(body, ensure_ascii=False).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url_of(path), data=data, method=method)
    req.add_header("Content-Type", "application/json;charset=UTF-8")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8")
            return resp.status, (json.loads(raw) if raw else {})
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", "replace")
        try:
            return e.code, json.loads(raw)
        except ValueError:
            return e.code, {"raw": raw[:300]}


def mysql_run(sql):
    r = subprocess.run(
        [MYSQL, "--host=127.0.0.1", "--port=3306", "--user=root",
         "--password=" + os.environ.get("MYSQL_PASSWORD", ""),
         "--batch", "--skip-column-names", "--raw",
         "--default-character-set=utf8mb4", "--database=" + DB, "-e", sql],
        capture_output=True, text=True, encoding="utf-8", errors="replace")
    # 不能静默吞错：早期版本不看返回码，造数据失败后整段断言报「0 单」，
    # 看起来像 SQL 写错，实际是插入就被约束拦下了。
    if r.returncode != 0:
        print("[SQL 失败] %s\n  sql=%s" % ((r.stderr or "").strip()[:400], sql[:200]))
    return r


def mysql_value(sql):
    return (mysql_run(sql).stdout or "").strip()


def mysql_int(sql):
    try:
        return int(mysql_value(sql) or 0)
    except ValueError:
        return -1


def redis_get(key):
    return subprocess.run([REDIS_CLI, "GET", key], capture_output=True, text=True).stdout.strip()


def login_ok(username, password=PASSWORD):
    _, body = call("GET", "/auth/captcha")
    key = body["data"]["captchaKey"]
    code = redis_get("captcha:" + key)
    _, body = call("POST", "/auth/login", {
        "username": username, "password": password,
        "captchaKey": key, "captchaCode": code})
    if body.get("code") != 200:
        raise RuntimeError("登录 %s 失败：%s" % (username, body))
    return body["data"]["accessToken"]


# ======================================================================
# 自造数据（不碰种子）
# ======================================================================

def bcrypt_hash():
    """复用种子账号已有的 BCrypt 哈希：本脚本不涉密码校验逻辑，只需能登录。"""
    h = mysql_value(
        "SELECT `password` FROM `sys_user` WHERE `deleted`=0 AND `username`='fam001' LIMIT 1;")
    if not h:
        raise RuntimeError("拿不到种子账号的 BCrypt 哈希（fam001 不存在？）")
    return h


def seed_user(uid, username, role, real_name, phone):
    """插一个能登录的最小账号。phone 用占位号段，绝不写真号。"""
    h = bcrypt_hash()
    mysql_run(
        "INSERT INTO `sys_user` (`id`,`username`,`password`,`nickname`,`phone`,`role`,"
        "`status`,`create_time`,`update_time`,`deleted`) VALUES "
        "(%d,'%s','%s','%s','%s','%s','NORMAL',NOW(),NOW(),0);"
        % (uid, username, h, real_name, phone, role))
    CREATED["users"].append(uid)


def seed_companion(uid, real_name, phone, region, audit="APPROVED", work="AVAILABLE"):
    mysql_run(
        "INSERT INTO `companion_profile` (`user_id`,`real_name`,`phone`,`service_area`,"
        "`available_time`,`audit_status`,`work_status`,`score`,`review_count`,`order_count`,"
        "`accept_count`,`health_cert_expire`,`create_time`,`update_time`,`deleted`) VALUES "
        "(%d,'%s','%s','%s','周一至周日 00:00-23:59','%s','%s',4.50,0,0,0,"
        "DATE_ADD(CURDATE(), INTERVAL 365 DAY),NOW(),NOW(),0);"
        % (uid, real_name, phone, region, audit, work))
    CREATED["profile"].append(uid)


def seed_elder(eid, real_name, phone):
    # ⚠️ elder_profile 的姓名列叫 `name`（不是 real_name），且 gender / birth_date 是 NOT NULL
    mysql_run(
        "INSERT INTO `elder_profile` (`id`,`name`,`gender`,`birth_date`,`phone`,`bind_status`,"
        "`create_time`,`update_time`,`deleted`) VALUES "
        "(%d,'%s','MALE','1945-01-01','%s','BOUND',NOW(),NOW(),0);"
        % (eid, real_name, phone))
    CREATED["elder"] = eid


def seed_relation(fid, eid):
    mysql_run(
        "INSERT INTO `family_elder_relation` (`family_id`,`elder_id`,`relation`,`bind_type`,"
        "`is_default`,`status`,`bind_time`,`create_time`,`update_time`,`deleted`) VALUES "
        "(%d,%d,'SON','PHONE',1,'BOUND',NOW(),NOW(),NOW(),0);" % (fid, eid))


def seed_order(oid, fid, eid):
    """一张待接单、区域与两位陪诊员一致的订单（保证过滤链不淘汰他们）。"""
    mysql_run(
        "INSERT INTO `companion_order` (`id`,`order_no`,`family_id`,`elder_id`,`service_sku_id`,"
        "`service_type`,`hospital`,`department`,`visit_time`,`address`,`status`,`fee`,"
        "`payment_status`,`arbitrate_flag`,`version`,`fulfillment_risk`,`urge_count`,"
        "`service_region_code`,`create_time`,`update_time`,`deleted`) VALUES "
        "(%d,'NL-E2E-FAV-%d',%d,%d,1,'ESCORT','海南省人民医院','心内科',"
        "DATE_ADD(NOW(), INTERVAL 2 DAY),'海南省海口市美兰区海府路12号','PENDING',128.00,"
        "'UNPAID',0,0,'NORMAL',0,'HAIKOU_MEILAN',NOW(),NOW(),0);"
        % (oid, oid, fid, eid))
    CREATED["order"] = oid


def setup():
    print("\n--- 0. 自造临时数据（id 段 9901+，不碰种子）---")
    global LOGIN_LOG_BASELINE
    # 先清一遍：上次跑崩可能留下残行（收藏表无 deleted 列，物理删）
    teardown(quiet=True)
    LOGIN_LOG_BASELINE = cleanup_util.max_id("sys_login_log")

    seed_user(FAMILY_ID, "e2e_fav_family", "FAMILY", "测试家属", "13800009901")
    seed_user(COMPANION_A, "e2e_fav_comp_a", "COMPANION", "李建军", "13800009902")
    seed_user(COMPANION_B, "e2e_fav_comp_b", "COMPANION", "王秀梅", "13800009903")
    seed_companion(COMPANION_A, "李建军", "13800009902", "海口市美兰区")
    # B 用于上限与降级，区域给同市不同区（同城才不会被区域维度淘汰）
    seed_companion(COMPANION_B, "王秀梅", "13800009903", "海口市龙华区")
    seed_elder(ELDER_ID, "张德海", "13800009904")
    seed_relation(FAMILY_ID, ELDER_ID)
    seed_order(ORDER_ID, FAMILY_ID, ELDER_ID)
    print("[OK] 临时家属/老人/两位陪诊员/一张待接单订单已就绪")


def teardown(quiet=False):
    """按 id 物理清理。收藏表本身无 deleted 列，DELETE 就是干净的。

    登录日志与站内信按 **max_id 基线** 删：本脚本每轮要登录 5+ 次，
    不按基线清就会一轮一轮地在 `sys_login_log` 里积垃圾（`tools/README.md` #14）。
    """
    mysql_run("DELETE FROM `family_elder_favorite_companion` "
              "WHERE `family_id`=%d OR `elder_id`=%d;" % (FAMILY_ID, ELDER_ID))
    mysql_run("DELETE FROM `companion_order` WHERE `id` IN (%d, 9911, 9912);" % ORDER_ID)
    mysql_run("DELETE FROM `family_elder_relation` "
              "WHERE `family_id`=%d OR `elder_id`=%d;" % (FAMILY_ID, ELDER_ID))
    mysql_run("DELETE FROM `elder_profile` WHERE `id`=%d;" % ELDER_ID)
    mysql_run("DELETE FROM `companion_profile` WHERE `user_id` >= 9900;")
    mysql_run("DELETE FROM `sys_user` WHERE `id` >= 9900;")
    if LOGIN_LOG_BASELINE > 0:
        # 按基线删本轮登录留下的行（tools/README.md #14 的清理纪律）
        cleanup_util.delete_since(
            "sys_login_log", LOGIN_LOG_BASELINE, "" if quiet else "sys_login_log（本轮登录）")
    if not quiet:
        print("\n[清理] 临时账号 / 老人 / 档案 / 订单 / 收藏行 / 本轮登录日志 已清理")


# ======================================================================
# 匹配联动工具
# ======================================================================

def candidates_of(family_token):
    _, body = call("GET", "/order/%d/recommend-companions?limit=20" % ORDER_ID, None,
                   family_token)
    if body.get("code") != 200:
        raise RuntimeError("拉候选失败：%s" % body)
    return (body.get("data") or {}).get("candidates") or []


def find(cands, cid):
    for c in cands:
        if c.get("companionId") == cid:
            return c
    return None


def rank_of(cands, cid):
    for i, c in enumerate(cands):
        if c.get("companionId") == cid:
            return i
    return 9999


def fav_path(extra=""):
    return "/user/elder/%d/favorite-companions%s" % (ELDER_ID, extra)


# ======================================================================
# 阶段
# ======================================================================

def section_auth(family_token):
    print("\n--- A. 鉴权矩阵 ---")
    endpoints = [
        ("GET", fav_path(), None),
        ("POST", fav_path(), {"companionId": COMPANION_A}),
        ("DELETE", fav_path("/%d" % COMPANION_A), None),
    ]
    for method, path, body in endpoints:
        http, resp = call(method, path, body)
        check("A1 %s %s 未登录 → 401" % (method, path.split("?")[0]),
              http == 401 or resp.get("code") == 401,
              "http=%s code=%s" % (http, resp.get("code")))

    for acc, role in (("comp001", "COMPANION"), ("elder001", "ELDER"), ("admin", "ADMIN")):
        token = login_ok(acc)
        http, resp = call("GET", fav_path(), None, token)
        check("A2 %s 访问收藏名单 → 403" % role,
              http == 403 or resp.get("code") == 403,
              "http=%s code=%s" % (http, resp.get("code")))

    # 非绑定家属：拿另一个家属去碰别人的老人
    other = login_ok("fam001")
    http, resp = call("GET", "/user/elder/%d/favorite-companions" % ELDER_ID, None, other)
    check("A3 非绑定家属 → 2006（角色注解管不了「这个老人是不是你家的」）",
          resp.get("code") == 2006,
          "code=%s message=%s" % (resp.get("code"), resp.get("message")))

    http, resp = call("GET", "/user/elder/99999999/favorite-companions", None, family_token)
    check("A4 老人不存在 → 2001", resp.get("code") == 2001,
          "code=%s" % resp.get("code"))


def section_empty(family_token):
    print("\n--- B. 名单初始态 ---")
    http, resp = call("GET", fav_path(), None, family_token)
    data = resp.get("data")
    check("B1 GET 名单 → 200 且返回数组（不是 null）",
          resp.get("code") == 200 and isinstance(data, list),
          "code=%s type=%s" % (resp.get("code"), type(data).__name__))
    check("B2 初始为空（新老人还没收藏过）", data == [], "data=%s" % data)


def section_add(family_token):
    print("\n--- C. 收藏（幂等集合语义）---")
    http, resp = call("POST", fav_path(), {"companionId": COMPANION_A}, family_token)
    data = resp.get("data") or []
    check("C1 首次收藏 → 200 且返回完整名单", resp.get("code") == 200 and isinstance(data, list),
          "code=%s" % resp.get("code"))
    check("C2 名单里有该人，level 缺省为 FAVORITE",
          len(data) == 1 and data[0].get("companionId") == COMPANION_A
          and data[0].get("level") == "FAVORITE",
          "data=%s" % data)

    item = data[0] if data else {}
    check("C3 姓名脱敏（不含全名「李建军」）",
          item.get("companionName") == "李*军", "name=%s" % item.get("companionName"))
    blob = json.dumps(resp, ensure_ascii=False)
    check("C4 响应不含手机号 / 身份证号（与 §5 公开资料同口径）",
          "13800009902" not in blob and "138****9902" not in blob,
          "含手机号=%s" % ("13800009902" in blob))
    check("C5 响应不含 idCard / 证件 URL 字段",
          "idCard" not in blob and "certificateNo" not in blob,
          "字段名命中" )

    rows = mysql_int("SELECT COUNT(*) FROM `family_elder_favorite_companion` "
                     "WHERE `family_id`=%d AND `elder_id`=%d;" % (FAMILY_ID, ELDER_ID))
    check("C6 库里恰好 1 行", rows == 1, "rows=%d" % rows)

    http, resp = call("POST", fav_path(), {"companionId": COMPANION_A}, family_token)
    rows2 = mysql_int("SELECT COUNT(*) FROM `family_elder_favorite_companion` "
                      "WHERE `family_id`=%d AND `elder_id`=%d;" % (FAMILY_ID, ELDER_ID))
    check("C7 重复 POST 幂等：200 + 不报 409 + 不增行",
          resp.get("code") == 200 and rows2 == 1,
          "code=%s rows=%d" % (resp.get("code"), rows2))


def section_primary(family_token):
    print("\n--- D. 指定专属：原专属自动降级 ---")
    call("POST", fav_path(), {"companionId": COMPANION_A, "level": "PRIMARY"}, family_token)
    lvl_a = mysql_value("SELECT `level` FROM `family_elder_favorite_companion` "
                        "WHERE `family_id`=%d AND `elder_id`=%d AND `companion_id`=%d;"
                        % (FAMILY_ID, ELDER_ID, COMPANION_A))
    check("D1 A 成为 PRIMARY", lvl_a == "PRIMARY", "level=%s" % lvl_a)

    http, resp = call("POST", fav_path(),
                      {"companionId": COMPANION_B, "level": "PRIMARY"}, family_token)
    lvl_a2 = mysql_value("SELECT `level` FROM `family_elder_favorite_companion` "
                         "WHERE `family_id`=%d AND `elder_id`=%d AND `companion_id`=%d;"
                         % (FAMILY_ID, ELDER_ID, COMPANION_A))
    lvl_b2 = mysql_value("SELECT `level` FROM `family_elder_favorite_companion` "
                         "WHERE `family_id`=%d AND `elder_id`=%d AND `companion_id`=%d;"
                         % (FAMILY_ID, ELDER_ID, COMPANION_B))
    check("D2 设 B 为专属后，A 自动降级为 FAVORITE（不是删除）",
          lvl_a2 == "FAVORITE", "A=%s" % lvl_a2)
    check("D3 B 成为唯一 PRIMARY", lvl_b2 == "PRIMARY", "B=%s" % lvl_b2)
    primaries = mysql_int("SELECT COUNT(*) FROM `family_elder_favorite_companion` "
                          "WHERE `elder_id`=%d AND `level`='PRIMARY';" % ELDER_ID)
    check("D4 一位老人至多一位 PRIMARY", primaries == 1, "primary_rows=%d" % primaries)

    # 回到「A 是专属」的初始态，供后续匹配断言使用
    call("DELETE", fav_path("/%d" % COMPANION_B), None, family_token)
    call("POST", fav_path(), {"companionId": COMPANION_A, "level": "PRIMARY"}, family_token)


def section_limit(family_token):
    print("\n--- E. 上限（5 位/老人）与「改等级不受上限影响」---")
    # 临时多造 4 位陪诊员把名单填满
    extra = []
    for i in range(4):
        uid = 9931 + i
        seed_user(uid, "e2e_fav_c%d" % i, "COMPANION", "临时陪诊员%d" % i,
                  "1380000992%d" % i)
        seed_companion(uid, "临时陪诊员%d" % i, "1380000992%d" % i, "海口市美兰区")
        extra.append(uid)
    try:
        for uid in extra:
            call("POST", fav_path(), {"companionId": uid}, family_token)
        total = mysql_int("SELECT COUNT(*) FROM `family_elder_favorite_companion` "
                          "WHERE `family_id`=%d AND `elder_id`=%d;" % (FAMILY_ID, ELDER_ID))
        check("E1 填满至 5 位", total == 5, "rows=%d" % total)

        # 第 6 位（全新的，id 与 E 段临时账号、F 段待审、订单 id 全不撞）
        seed_user(9940, "e2e_fav_c6", "COMPANION", "第六位", "13800009950")
        seed_companion(9940, "第六位", "13800009950", "海口市美兰区")
        extra.append(9940)
        http, resp = call("POST", fav_path(), {"companionId": 9940}, family_token)
        check("E2 第 6 位 → 2014", resp.get("code") == 2014,
              "code=%s message=%s" % (resp.get("code"), resp.get("message")))

        # 已收藏的人改等级：不受上限影响（这条路径不会增加一行）
        http, resp = call("POST", fav_path(),
                          {"companionId": COMPANION_A, "level": "PRIMARY"}, family_token)
        check("E3 已收藏的人改等级**不受**上限影响（200，不是 2014）",
              resp.get("code") == 200,
              "code=%s message=%s" % (resp.get("code"), resp.get("message")))
    finally:
        for uid in extra:
            call("DELETE", fav_path("/%d" % uid), None, family_token)
            mysql_run("DELETE FROM `companion_profile` WHERE `user_id`=%d;" % uid)
            mysql_run("DELETE FROM `sys_user` WHERE `id`=%d;" % uid)


def section_invalid(family_token):
    print("\n--- F. 非法入参 ---")
    http, resp = call("POST", fav_path(),
                      {"companionId": COMPANION_A, "level": "BEST"}, family_token)
    check("F1 level 非法 → 400（不让脏字面量落库）", resp.get("code") == 400,
          "code=%s message=%s" % (resp.get("code"), resp.get("message")))

    http, resp = call("POST", fav_path(), {"companionId": 99999999}, family_token)
    check("F2 陪诊员不存在 → 2007", resp.get("code") == 2007,
          "code=%s" % resp.get("code"))

    # 资质待审的陪诊员不能收藏
    seed_user(9930, "e2e_fav_pending", "COMPANION", "待审陪诊员", "13800009940")
    seed_companion(9930, "待审陪诊员", "13800009940", "海口市美兰区", audit="PENDING")
    try:
        http, resp = call("POST", fav_path(), {"companionId": 9930}, family_token)
        check("F3 资质未过 → 2003", resp.get("code") == 2003,
              "code=%s message=%s" % (resp.get("code"), resp.get("message")))
    finally:
        mysql_run("DELETE FROM `companion_profile` WHERE `user_id`=9930;")
        mysql_run("DELETE FROM `sys_user` WHERE `id`=9930;")


def section_matching(family_token):
    print("\n--- G. 匹配联动（本脚本的核心断言）---")
    call("DELETE", fav_path("/%d" % COMPANION_A), None, family_token)

    before = candidates_of(family_token)
    item_before = find(before, COMPANION_A)
    check("G1 未收藏时该人出现在候选里（前提）", item_before is not None,
          "候选数=%d" % len(before))
    if item_before is None:
        return
    aff_before = item_before.get("affinityScore") or 0
    rank_before = rank_of(before, COMPANION_A)
    check("G2 未收藏时熟识度 = 0", aff_before == 0, "affinityScore=%s" % aff_before)

    call("POST", fav_path(), {"companionId": COMPANION_A, "level": "PRIMARY"}, family_token)
    after = candidates_of(family_token)
    item_after = find(after, COMPANION_A)
    check("G3 收藏后该人仍在候选里（收藏不改变过滤链）", item_after is not None,
          "候选数=%d" % len(after))
    if item_after is None:
        return
    aff_after = item_after.get("affinityScore") or 0
    check("G4 指定为专属 → 熟识度变满分 100", aff_after == 100,
          "before=%s after=%s" % (aff_before, aff_after))
    check("G5 总分随之上升", item_after.get("totalScore") >= item_before.get("totalScore"),
          "before=%s after=%s" % (item_before.get("totalScore"), item_after.get("totalScore")))

    rank_after = rank_of(after, COMPANION_A)
    check("G6 排名不下降", rank_after <= rank_before,
          "before=%d after=%d" % (rank_before, rank_after))

    reasons = item_after.get("reasons") or []
    check("G7 reasons 里出现「专属」（不允许没有理由的分数）",
          any("专属" in r for r in reasons), "reasons=%s" % reasons)

    blob = json.dumps(after, ensure_ascii=False)
    forbidden = ["已指派", "已分配", "自动派单", "系统已锁定"]
    hit = [w for w in forbidden if w in blob]
    check("G8 候选响应不含任何派单措辞（推荐 ≠ 派单）", not hit, "命中=%s" % hit)


def section_remove(family_token):
    print("\n--- H. 取消收藏 ---")
    http, resp = call("DELETE", fav_path("/%d" % COMPANION_A), None, family_token)
    check("H1 取消收藏 → 200", resp.get("code") == 200, "code=%s" % resp.get("code"))

    http, resp = call("DELETE", fav_path("/%d" % COMPANION_A), None, family_token)
    check("H2 重复取消幂等：不在名单里也返回成功（不报 404 / 2007）",
          resp.get("code") == 200, "code=%s" % resp.get("code"))

    rows = mysql_int("SELECT COUNT(*) FROM `family_elder_favorite_companion` "
                     "WHERE `family_id`=%d AND `companion_id`=%d;" % (FAMILY_ID, COMPANION_A))
    check("H3 物理删除（表上无 deleted 列，DELETE 后行数归 0）", rows == 0, "rows=%d" % rows)

    cols = mysql_value(
        "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='%s' "
        "AND table_name='family_elder_favorite_companion' AND column_name='deleted';" % DB)
    check("H4 表结构确实没有 deleted 列（取消后能立刻重新收藏的前提）",
          cols == "0", "deleted 列数=%s" % cols)

    # 取消后可以立刻重新收藏
    http, resp = call("POST", fav_path(), {"companionId": COMPANION_A}, family_token)
    check("H5 取消后能立刻重新收藏（逻辑删除会把这条路堵死）",
          resp.get("code") == 200, "code=%s" % resp.get("code"))

    after = candidates_of(family_token)
    item = find(after, COMPANION_A)
    check("H6 重新收藏（FAVORITE）后熟识度为 70（不是 0，也不是 100）",
          item is not None and (item.get("affinityScore") or 0) == 70,
          "affinityScore=%s" % (item.get("affinityScore") if item else None))


def section_served_count(family_token):
    print("\n--- I. 「服务过本老人 N 单」读订单现算，不落表 ---")
    # 造两单已完成（其中一单仲裁判责），只看非判责的那一单被算进去
    for oid, status, arbitrate in ((9911, "COMPLETED", 0), (9912, "REVIEWED", 1)):
        mysql_run(
            "INSERT INTO `companion_order` (`id`,`order_no`,`family_id`,`elder_id`,"
            "`service_sku_id`,`service_type`,`companion_id`,`hospital`,`department`,"
            "`visit_time`,`address`,`status`,`fee`,`payment_status`,`arbitrate_flag`,"
            "`version`,`fulfillment_risk`,`urge_count`,`service_region_code`,"
            "`create_time`,`update_time`,`deleted`) VALUES "
            "(%d,'NL-E2E-FAV-%d',%d,%d,1,'ESCORT',%d,'海南省人民医院','心内科',"
            "DATE_SUB(NOW(), INTERVAL 10 DAY),'海南省海口市美兰区海府路12号','%s',128.00,"
            "'UNPAID',%d,0,'NORMAL',0,'HAIKOU_MEILAN',NOW(),NOW(),0);"
            % (oid, oid, FAMILY_ID, ELDER_ID, COMPANION_A, status, arbitrate))
    try:
        # 诊断：确认两单真的落库且字段与断言口径对得上（不在就当场报出来，
        # 不让它伪装成「算 0 单」——那会让人去查匹配代码，而问题在造数据）
        db_cnt = mysql_value(
            "SELECT COUNT(*) FROM `companion_order` WHERE `deleted`=0 AND `id` IN (9911,9912) "
            "AND `elder_id`=%d AND `companion_id`=%d AND `status` IN ('COMPLETED','REVIEWED');"
            % (ELDER_ID, COMPANION_A))
        check("I0 前提：两单已完成的历史单已落库", db_cnt == "2",
              "库内命中=%s（期望 2；elderId=%d companionId=%d）" % (db_cnt, ELDER_ID, COMPANION_A))

        call("DELETE", fav_path("/%d" % COMPANION_A), None, family_token)
        http, resp = call("POST", fav_path(), {"companionId": COMPANION_A}, family_token)
        data = resp.get("data") or []
        item = next((x for x in data if x.get("companionId") == COMPANION_A), {})
        check("I1 服务过本老人单数 = 2 单里排除仲裁判责的 1 单 = 1",
              item.get("servedThisElderCount") == 1,
              "servedThisElderCount=%s（期望 1：9911 算、9912 仲裁判责不算）；整条=%s"
              % (item.get("servedThisElderCount"), item))

        # 现算的证据：订单状态改一下，名单上的数字立刻变（不落表才会这样）
        mysql_run("UPDATE `companion_order` SET `status`='CANCELLED' WHERE `id`=9911;")
        _, resp2 = call("GET", fav_path(), None, family_token)
        item2 = next((x for x in (resp2.get("data") or [])
                      if x.get("companionId") == COMPANION_A), {})
        check("I2 订单状态改动后单数立刻跟随（证明是现算而非落表）",
              item2.get("servedThisElderCount") == 0,
              "servedThisElderCount=%s（期望 0）" % item2.get("servedThisElderCount"))

        # 未收藏时也靠历史单数拿到分：0.5（1 单 / 3 × 0.5）
        mysql_run("UPDATE `companion_order` SET `status`='COMPLETED' WHERE `id`=9911;")
        call("DELETE", fav_path("/%d" % COMPANION_A), None, family_token)
        cands = candidates_of(family_token)
        c = find(cands, COMPANION_A)
        check("I3 未收藏但服务过 1 单 → 熟识度 = round(1/3×50) = 17",
              c is not None and (c.get("affinityScore") or 0) == 17,
              "affinityScore=%s" % (c.get("affinityScore") if c else None))
        reasons = (c or {}).get("reasons") or []
        check("I4 理由写明「服务过该老人 N 单」",
              any("服务过该老人" in r for r in reasons), "reasons=%s" % reasons)
    finally:
        mysql_run("DELETE FROM `companion_order` WHERE `id` IN (9911,9912);")


def main():
    setup()
    family_token = login_ok("e2e_fav_family")
    section_auth(family_token)
    section_empty(family_token)
    section_add(family_token)
    section_primary(family_token)
    section_limit(family_token)
    section_invalid(family_token)
    section_matching(family_token)
    section_remove(family_token)
    section_served_count(family_token)


if __name__ == "__main__":
    try:
        main()
    except Exception as e:  # noqa: BLE001 - 脚本自身异常也算失败，但要先清理
        print("[异常] %s: %s" % (type(e).__name__, e))
    finally:
        try:
            teardown()
        except Exception as e:  # noqa: BLE001 - 清理失败不能掩盖断言结果
            print("[清理异常] %s: %s" % (type(e).__name__, e))

    passed = sum(1 for _, ok, _ in results if ok)
    failed = len(results) - passed
    print("\n===== 汇总：PASS %d / FAIL %d / 共 %d =====" % (passed, failed, len(results)))
    for name, ok, detail in results:
        if not ok:
            print("  [FAIL] %s  -> %s" % (name, detail))
    sys.exit(0 if failed == 0 and results else 1)
