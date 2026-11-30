# 交付前自检清单（银龄伴诊）

> 每次改动收尾按本文的顺序走一遍。任一步红了先修再继续，不要在没跑过的情况下声称通过。
>
> 命令默认在仓库根目录执行；CI 的等价命令见 `.github/workflows/ci.yml`。

## 1 · 静态门禁（零依赖，秒级，排最前）

```bash
python tools/ai_flow/gate_check.py --all-md
python tools/scan_bad_chars.py
```

- `gate_check.py` 覆盖：密钥体检、指标字典人读面↔机器面、FAQ 锚点、错误码双向一致、页面编号双向一致、
  角色集合三处一致、状态色表↔组件映射、Markdown 三项校验。分段跑用 `--only <id>`，可选值见 `--help`。
- 坏字符扫描不在 `gate_check.py` 里，是独立脚本（CI 的 static-gates job 单独跑它）。
- 判据：退出码 0，输出里没有 FAIL。

## 2 · 前端

```bash
cd frontend && pnpm run lint:check && pnpm run test && pnpm run build
cd ..
```

- 顺序有讲究：lint 不编译 SCSS，样式错误只有 build 能抓。
- 判据：三条全绿，ESLint 0 警告。

## 3 · 后端

```bash
cd backend && mvn -B verify
cd ..
```

- `verify` 会跑单测并产出 jacoco；测试里有 `@SpringBootTest` 会拉起 Spring 上下文、连 Flyway 建表灌种子，
  需要本地 MySQL 与 Redis 可用。跑不动就如实说明，不要假装通过。
- 判据：`Tests run` 全绿、`BUILD SUCCESS`。

## 4 · AI 助手服务（改了 `ai-service/` 才跑）

```bash
python -m pytest ai-service/tests -q
```

- 核心断言不依赖 LLM 与网络，没配模型也要绿。

## 5 · 人工判断项（命令查不出来的那几条）

- [ ] 改动文件清单已列明，且落在 `feature/...` / `bugfix/...` / `docs/...` 分支上（只改文档且经确认可免开分支）。
- [ ] 接口改动：先改 `docs/api/<module>.md`，再改后端（带 Knife4j 注解），再改前端 `@/api/<module>.js`。
- [ ] 错误码改动：`ResultCode.java` 与 `docs/api/README.md` 错误码总表两处都改了。
- [ ] 新增「返回全名」的位置：已在 `docs/agents/business-rules.md` §4.6 台账登记（位置 / 守卫点 / 理由）。
- [ ] 脱敏字段走 `MaskUtil`；日志不含身份证号 / 完整手机号 / 密码；localStorage 没写敏感信息。
- [ ] 订单状态流转走 `OrderStatus.canTransitTo(...)`，`OrderStatusTest` 通过。
- [ ] 前端交互改动已按 `docs/agents/interaction-checklist.md` 自查；新踩的坑已补进该清单。
- [ ] 老人模式（`<html class="elderly-mode">`）下字号 / 触控区域 / 菜单隐藏行为符合预期。
- [ ] 没有提交 `.env*` / `application-local.*` / 含真实密码的配置。
- [ ] 没有出现「建议服用 / 推荐剂量 / 诊断为 / 可能是 XX 病」等违规文案。
- [ ] 引用仓库规模数字前跑了 `python tools/repo_metrics.py` 并注明基线 ref。
- [ ] 本单元命中 `docs/agents/git-workflow.md` §7.4.2 的打标签判据时，已把建议标签名报给用户等确认。

## 6 · 收尾

- 全绿后再按 `docs/agents/git-workflow.md` 的分支模型提交，提交信息用简洁英文。
- 本地全量一键跑（等价于上面 1–4 步）：`tools/verify_all.ps1`。
