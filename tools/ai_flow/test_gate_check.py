#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""gate_check.py「悬空路径」检查的回归测试（纯 stdlib，不连数据库 / 网络）。

从仓库根目录运行（两种写法等价）：

    python tools/ai_flow/test_gate_check.py
    python -m unittest tools.ai_flow.test_gate_check

导入 gate_check 只触发模块级常量与函数定义
（`if __name__ == "__main__"` 守卫在文件末尾），不会改任何文件。

覆盖三条曾经踩过的坑：

1. **被 .gitignore 忽略的文件不算悬空** —— 本地 `.env` 在 CI 的全新检出里
   不存在，但文档引用它是合法的（2026-11-23 实际把 CI 顶红的那次）。
2. **真·不存在的路径仍然要报** —— 不能因为放宽就把门禁放瞎。
3. **Windows 换行不能吃掉匹配** —— `text=True` 时 Python 把 \n 翻成 \r\n，
   git 的 --stdin 会把行尾 \r 当成路径的一部分，规则被静默跳过。
"""

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

# 让本文件既能直接跑，也能被 `python -m unittest tools.ai_flow...` 收集
sys.path.insert(0, str(Path(__file__).resolve().parent))

import gate_check as gc  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parents[2]

BT = chr(96)


class GitIgnoredPathsTest(unittest.TestCase):
    """git_ignored_paths：规则本体在 .gitignore，脚本不再抄第二份。"""

    def test_ignored_env_file_is_reported_as_ignored(self):
        """ai-service/.env 被 .gitignore 忽略 —— 必须被识别成「忽略」。"""
        ignored = gc.git_ignored_paths(["ai-service/.env"])
        self.assertIn("ai-service/.env", ignored)

    def test_tracked_file_is_not_ignored(self):
        """已入库的文件不算被忽略 —— 否则门禁会把自己的源码当悬空。"""
        ignored = gc.git_ignored_paths(["frontend/package.json"])
        self.assertNotIn("frontend/package.json", ignored)

    def test_empty_input_returns_empty_set(self):
        self.assertEqual(gc.git_ignored_paths([]), set())

    def test_works_when_file_absent_on_disk(self):
        """被忽略的文件在 CI 上根本不存在 —— 判断不能依赖文件是否在磁盘上。"""
        with tempfile.TemporaryDirectory() as tmp:
            # 造一个独立的小仓库，复现 CI 的「全新检出」状态
            subprocess.run(["git", "init", "-q"], cwd=tmp, check=True)
            (Path(tmp) / ".gitignore").write_text("secret.env\n", encoding="utf-8")
            proc = subprocess.run(
                ["git", "check-ignore", "--stdin", "--no-index"],
                cwd=tmp,
                input=b"secret.env\n",
                capture_output=True,
            )
            self.assertEqual(proc.returncode, 0)
            self.assertIn(b"secret.env", proc.stdout)


class CheckMdPathsTest(unittest.TestCase):
    """check_md_paths：悬空路径判定。"""

    def test_ignored_path_is_not_dangling(self):
        """引用被 .gitignore 忽略的文件 → 不算悬空（CI 上它本来就不存在）。"""
        text = "见 " + BT + "ai-service/.env" + BT + " 与 " + BT + "ai-service/.env.example" + BT
        missing = gc.check_md_paths(text)
        self.assertNotIn("ai-service/.env", missing)

    def test_existing_path_is_not_dangling(self):
        """引用真实存在的文件 → 不算悬空。"""
        text = "见 " + BT + "frontend/package.json" + BT
        self.assertNotIn("frontend/package.json", gc.check_md_paths(text))

    def test_missing_path_is_still_dangling(self):
        """引用真·不存在的文件 → 必须报悬空（不能把门禁放瞎）。"""
        text = "见 " + BT + "docs/api/99-does-not-exist.md" + BT
        self.assertIn("docs/api/99-does-not-exist.md", gc.check_md_paths(text))

    def test_non_repo_path_is_skipped(self):
        """非仓库内前缀（如 https 链接）不在检查范围。"""
        text = "见 " + BT + "https://github.com/example/repo" + BT
        self.assertEqual(gc.check_md_paths(text), [])

    def test_duplicate_paths_are_deduped(self):
        """同一路径引用多次 → 只报一次。"""
        text = ("见 " + BT + "docs/api/99-missing.md" + BT + " 与 "
                + BT + "docs/api/99-missing.md" + BT)
        missing = gc.check_md_paths(text)
        self.assertEqual(missing.count("docs/api/99-missing.md"), 1)


class PathCheckExemptTest(unittest.TestCase):
    """path_check_exempt：历史存档豁免「悬空路径」，但圆栏照查。

    判据与 CHANGELOG.md 同一套：**快照类文档**引用当时的路径，
    文件后来被删/改名是文档的性质，不是错误。让快照随今天改名而失效
    等于篡改历史 —— 正确做法是新文档指向现在的位置。
    """

    def test_archive_dir_is_exempt(self):
        self.assertTrue(gc.path_check_exempt(
            "docs/plan/archive/2026-09-28-convergence-iteration.md"))

    def test_review_dir_is_exempt(self):
        self.assertTrue(gc.path_check_exempt("docs/review/2026-09-17-m2-auth.md"))

    def test_changelog_still_exempt(self):
        """旧的单文件豁免不能被目录级改动误伤。"""
        self.assertTrue(gc.path_check_exempt("CHANGELOG.md"))

    def test_normal_doc_is_not_exempt(self):
        """普通文档不豁免 —— 否则门禁就放瞎了。"""
        for rel in ("docs/api/README.md", "AGENTS.md", "docs/plan/README.md"):
            self.assertFalse(gc.path_check_exempt(rel), rel)

    def test_prefix_lookalike_is_not_exempt(self):
        """`docs/reviewsomething/` 不应被 `docs/review/` 前缀咒语命中。"""
        self.assertFalse(gc.path_check_exempt("docs/reviewsomething/x.md"))

    def test_exempt_dir_files_are_skipped_by_check_markdown(self):
        """端到端：存档文件里的悬空路径不进结果，圆栏检查不受影响。"""
        # 用仓库内真实存在的存档文件跑一遍（它在 2026-11-24 确实有悬空路径）
        rel = "docs/plan/archive/2026-09-28-convergence-iteration.md"
        if not (REPO_ROOT / rel).is_file():
            self.skipTest("存档文件已改名，跳过正向断言")
        ok, detail, _ = gc.check_markdown(None, all_md=True)
        self.assertNotIn(rel + " -> ", detail)


class MdSkipDirsTest(unittest.TestCase):
    """all_md_files 的跳过范围：根层级 `reports/` 跳，任意层级构建产物跳。

    2026-11-25 修的缺陷：早先用 `any(seg in MD_SKIP_DIRS for seg in parts[:-1])`
    做**任意层级**匹配，`reports` 把入库的正式报告目录 `docs/reports/`（28 份 .md）
    一起静默跳过了 —— 围栏检查与路径检查双双漏检。
    """

    def test_docs_reports_is_scanned(self):
        """`docs/reports/` 是入库的正式报告目录，必须在扫描范围内。"""
        files = gc.all_md_files()
        hits = [f for f in files if f.startswith("docs/reports/")]
        self.assertTrue(hits, "docs/reports/ 下的 .md 一份都没被扫到 —— 跳过逻辑误伤了")
        self.assertIn("docs/reports/README.md", hits)

    def test_root_reports_is_skipped(self):
        """根 `reports/` 是 Playwright / e2e 产物（.gitignore 已忽略），必须跳过。"""
        files = gc.all_md_files()
        leaked = [f for f in files if f.startswith("reports/")]
        self.assertEqual(leaked, [], "根 reports/ 下的 .md 不该被扫到")

    def test_build_output_dirs_skipped_at_any_depth(self):
        """构建产物目录名在**任意层级**都要跳（node_modules/target/dist 等）。"""
        files = gc.all_md_files()
        for seg in gc.MD_SKIP_ANY_DIRS:
            leaked = [f for f in files if seg in f.split("/")[:-1]]
            self.assertEqual(leaked, [], "%s 下的 .md 不该被扫到" % seg)


class CheckRoleCodesTest(unittest.TestCase):
    """check_role_codes：后端 RoleConstants ↔ 前端 store ROLES ↔ theme.js KNOWN_ROLES。

    角色是跨语言契约。后端加了角色而前端没跟上时，那个角色会**静默用错主色**
    （落回 :root 的家属端蓝），不报错、不红任何测试 —— 这正是这道门禁要治的病。
    """

    def test_three_sources_agree_in_current_repo(self):
        ok, detail, _ = gc.check_role_codes()
        self.assertTrue(ok, detail)

    def test_backend_all_is_parsed(self):
        roles, err = gc.read_backend_roles()
        self.assertEqual(err, "")
        self.assertEqual(roles, {"ELDER", "FAMILY", "COMPANION", "ADMIN"})

    def test_store_roles_are_parsed(self):
        roles, err = gc.read_store_roles()
        self.assertEqual(err, "")
        self.assertEqual(roles, {"ELDER", "FAMILY", "COMPANION", "ADMIN"})

    def test_theme_roles_are_parsed(self):
        roles, err = gc.read_theme_roles()
        self.assertEqual(err, "")
        self.assertEqual(roles, {"ELDER", "FAMILY", "COMPANION", "ADMIN"})

    def test_extra_frontend_role_is_reported(self):
        """前端多出一个后端没有的角色 → 必须报出来（这正是要拦的漂移）。"""
        original = gc.read_theme_roles

        def fake_theme_roles():
            return {"ELDER", "FAMILY", "COMPANION", "ADMIN", "NURSE"}, ""

        gc.read_theme_roles = fake_theme_roles
        try:
            ok, detail, _ = gc.check_role_codes()
        finally:
            gc.read_theme_roles = original
        self.assertFalse(ok)
        self.assertIn("NURSE", detail)

    def test_missing_frontend_role_is_reported(self):
        """前端少一个后端已有的角色 → 同样必须报出来。"""
        original = gc.read_theme_roles

        def fake_theme_roles():
            return {"ELDER", "FAMILY"}, ""

        gc.read_theme_roles = fake_theme_roles
        try:
            ok, detail, _ = gc.check_role_codes()
        finally:
            gc.read_theme_roles = original
        self.assertFalse(ok)
        self.assertIn("COMPANION", detail)

    def test_unreadable_source_returns_failure_not_pass(self):
        """读不到源文件时必须 FAIL —— 不能把「查不了」当成「没问题」。"""
        original = gc.read_backend_roles

        def fake_backend_roles():
            return set(), "找不到文件"

        gc.read_backend_roles = fake_backend_roles
        try:
            ok, detail, _ = gc.check_role_codes()
        finally:
            gc.read_backend_roles = original
        self.assertFalse(ok)


class CheckStateColorsTest(unittest.TestCase):
    """check_state_colors：design.md §2.2 状态色表 ↔ NlStatusChip 的 SCOPES 映射。

    design.md §2.2 写着「**开发直接抄这张表**」—— 照抄的前提是它与真正生效的代码一致。
    漂了的后果是同一个「已完成」在订单 / 用药 / 消息三处不同色。
    """

    def test_current_repo_is_consistent(self):
        ok, detail, _ = gc.check_state_colors()
        self.assertTrue(ok, detail)

    def test_all_component_mappings_are_documented(self):
        """组件里的每一条 (scope, status) 都要在设计表里出现。"""
        scopes, err = gc.read_chip_scopes()
        self.assertEqual(err, "")
        rows, err = gc.read_design_state_rows()
        self.assertEqual(err, "")
        self.assertEqual(set(scopes) - set(rows), set())

    def test_all_design_rows_exist_in_component(self):
        """设计表里的每一行都要在组件里存在（表不能多写）。"""
        scopes, err = gc.read_chip_scopes()
        self.assertEqual(err, "")
        rows, err = gc.read_design_state_rows()
        self.assertEqual(err, "")
        self.assertEqual(set(rows) - set(scopes), set())

    def test_tone_vars_are_read_from_component_css(self):
        """tone → 颜色令牌的对应必须从组件自己的 CSS 里读，不在脚本里抄第二份。"""
        tone_vars, err = gc.read_chip_tone_vars()
        self.assertEqual(err, "")
        self.assertIn('success', tone_vars)
        self.assertIn('neutral', tone_vars)
        self.assertEqual(tone_vars['success'][0], '--nl-state-done')
        # neutral 档用的是 --nl-state-pending（不是 --nl-state-neutral）
        self.assertEqual(tone_vars['neutral'][0], '--nl-state-pending')

    def test_color_drift_is_reported(self):
        """组件改了颜色而表没改 → 必须报出来。"""
        original = gc.read_chip_scopes

        def fake_scopes():
            return {('order', 'COMPLETED'): 'info'}, ""

        gc.read_chip_scopes = fake_scopes
        try:
            ok, detail, _ = gc.check_state_colors()
        finally:
            gc.read_chip_scopes = original
        self.assertFalse(ok)
        self.assertIn("order/COMPLETED", detail)

    def test_missing_row_is_reported(self):
        """表里少一行 → 必须报出来（方向是「组件有设计表无」）。"""
        original = gc.read_design_state_rows

        def fake_rows():
            return {('order', 'COMPLETED'): ('--nl-state-done', '--nl-state-done-bg')}, ""

        gc.read_design_state_rows = fake_rows
        try:
            ok, detail, _ = gc.check_state_colors()
        finally:
            gc.read_design_state_rows = original
        self.assertFalse(ok)
        self.assertIn("组件有设计表无", detail)

    def test_extra_row_is_reported(self):
        """表里多一行（组件里没这条）→ 必须报出来（方向是「设计表有组件无」）。"""
        original = gc.read_chip_scopes

        def fake_scopes():
            return {('order', 'COMPLETED'): 'success'}, ""

        gc.read_chip_scopes = fake_scopes
        try:
            ok, detail, _ = gc.check_state_colors()
        finally:
            gc.read_chip_scopes = original
        self.assertFalse(ok)
        self.assertIn("设计表有组件无", detail)

    def test_unreadable_source_returns_failure_not_pass(self):
        """读不到源文件时必须 FAIL —— 不能把「查不了」当成「没问题」。"""
        original = gc.read_chip_scopes

        def fake_scopes():
            return {}, "找不到文件"

        gc.read_chip_scopes = fake_scopes
        try:
            ok, detail, _ = gc.check_state_colors()
        finally:
            gc.read_chip_scopes = original
        self.assertFalse(ok)


class PriceParityTest(unittest.TestCase):
    """check_price_parity：文档里的「带单位金额」必须落在 SKU 价格集合内（ADR-0025）。"""

    def test_normalize_money_strips_trailing_zeros(self):
        self.assertEqual("128", gc.normalize_money("128.00"))
        self.assertEqual("128", gc.normalize_money("128"))
        self.assertEqual("58.5", gc.normalize_money("58.50"))

    def test_sku_prices_are_parsed_from_v19(self):
        """真源解析：V19 种子必须解析出 6 个 SKU 的价格，否则门禁会静默放过一切。"""
        prices, err = gc.sku_prices()
        self.assertEqual("", err)
        self.assertIsNotNone(prices)
        # 6 个 base_price + 3 个非零 off_hours_extra（代办类是 0.00，归一后是 "0"）
        for expected in ("128", "98", "78", "68", "88", "58", "30"):
            self.assertIn(expected, prices, "V19 里应能解析到 %s" % expected)

    def test_current_repo_passes(self):
        ok, detail, _ = gc.check_price_parity()
        self.assertTrue(ok, detail)

    def test_unknown_amount_fails(self):
        """故意塞一个 999 元 → 必须 FAIL（并指出文件名），不能静默放过。"""
        # 探测文件是新建的 untracked 文件，把 git 过滤关掉才能扫到它
        original_globs, original_files = gc.PRICE_SCAN_GLOBS, gc.price_scan_files
        tmp = REPO_ROOT / "docs" / "api" / "_price_parity_probe.md"
        tmp.write_text("示例：这笔单 999 元。" + chr(10), encoding="utf-8")
        gc.PRICE_SCAN_GLOBS = ("docs/api/_price_parity_probe.md",)
        gc.price_scan_files = lambda: None
        try:
            ok, detail, diffs = gc.check_price_parity()
        finally:
            gc.PRICE_SCAN_GLOBS = original_globs
            gc.price_scan_files = original_files
            tmp.unlink(missing_ok=True)
        self.assertFalse(ok)
        self.assertTrue(diffs)
        self.assertIn("999", detail)

    def test_bare_numbers_without_unit_are_ignored(self):
        """不带单位的数字（距离 128 米 / 订单号片段）不能当成价格 —— 那会遍地误报。"""
        original_globs, original_files = gc.PRICE_SCAN_GLOBS, gc.price_scan_files
        tmp = REPO_ROOT / "docs" / "api" / "_price_parity_probe2.md"
        tmp.write_text("距陪诊地点约 128 米，超出 2000 米范围。" + chr(10), encoding="utf-8")
        gc.PRICE_SCAN_GLOBS = ("docs/api/_price_parity_probe2.md",)
        gc.price_scan_files = lambda: None
        try:
            ok, _detail, diffs = gc.check_price_parity()
        finally:
            gc.PRICE_SCAN_GLOBS = original_globs
            gc.price_scan_files = original_files
            tmp.unlink(missing_ok=True)
        self.assertTrue(ok)
        self.assertEqual([], diffs)

    def test_missing_source_fails_instead_of_passing(self):
        """读不到 V19 时必须 FAIL —— 不能把「查不了」当成「没问题」。"""
        original = gc.V19_SKY_SQL
        gc.V19_SKY_SQL = "backend/sql/_not_exists.sql"
        try:
            ok, _detail, _diffs = gc.check_price_parity()
        finally:
            gc.V19_SKY_SQL = original
        self.assertFalse(ok)


if __name__ == "__main__":
    unittest.main(verbosity=2)
