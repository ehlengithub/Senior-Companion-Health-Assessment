/**
 * 一次就医过程存证凭证包（展示版 · 纯前端组装与 A4 打印导出）
 *
 * 将订单详情页已拉取的 order / checkins / statusLogs / review 整理为结构化凭证模型，
 * 并支持生成独立的 A4 打印文档（供浏览器直接打印或「另存为 PDF」）。
 *
 * 合规说明（AGENTS.md §0.1）：
 * - 凭证仅用于陪诊过程留痕、家属复盘与服务核验，不构成医疗诊断或处方依据。
 * - 不写入 localStorage，不输出敏感日志，所有文本写入打印 HTML 前均做实体转义。
 */
import { CHECKIN_NODE_ORDER, formatDateTime, formatMoney } from '@/utils/format'

const NODE_LABELS = {
  DEPART: '陪诊员已出发',
  ARRIVE: '已到达医院',
  IN_CONSULT: '就诊中',
  TAKE_MEDICINE: '取药',
  LEAVE: '离院',
  FINISH: '陪诊结束'
}

const PRINT_IFRAME_ATTR = 'data-voucher-print'
const PRINT_CLEANUP_FALLBACK_MS = 60000

const pad2 = (n) => String(n).padStart(2, '0')

/**
 * 本地时区格式化为 "yyyy-MM-dd HH:mm:ss"（刻意不走 toISOString，避免 UTC 偏移与 T/Z 字符）
 */
export function formatLocalDateTime(date = new Date()) {
  const d = date instanceof Date && !Number.isNaN(date.getTime()) ? date : new Date()
  return (
    `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())} ` +
    `${pad2(d.getHours())}:${pad2(d.getMinutes())}:${pad2(d.getSeconds())}`
  )
}

/** HTML 实体转义（防 XSS；用普通字符串替换，不依赖正则） */
export function escapeHtml(value) {
  return String(value ?? '')
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#39;')
}

/** 仅允许 http/https/相对路径/data:image 图片地址进入打印文档，防止异常协议注入 */
export function sanitizeImageUrl(url) {
  const raw = String(url || '').trim()
  if (!raw) return ''
  const lower = raw.toLowerCase()
  if (
    lower.startsWith('http://') ||
    lower.startsWith('https://') ||
    lower.startsWith('/') ||
    lower.startsWith('data:image/')
  ) {
    return raw
  }
  return ''
}

/**
 * 轻量确定性存证摘要（双路 FNV-1a 32-bit 拼接为 16 位十六进制指纹）
 * 用于在凭证页展示「关键凭证链」内容摘要，便于核对是否一致。
 */
export function computeVoucherDigest(source) {
  const text = String(source ?? '')
  let h1 = 0x811c9dc5
  let h2 = 0x9e3779b9
  for (let i = 0; i < text.length; i += 1) {
    const code = text.charCodeAt(i)
    h1 ^= code
    h1 = Math.imul(h1, 0x01000193) >>> 0
    h2 ^= code + (i & 0xff)
    h2 = Math.imul(h2, 0x85ebca6b) >>> 0
  }
  const part1 = h1.toString(16).padStart(8, '0').toUpperCase()
  const part2 = h2.toString(16).padStart(8, '0').toUpperCase()
  return `${part1}-${part2}`
}

/**
 * 组装一次就医过程存证凭证模型
 *
 * @param {object} params
 * @param {object} params.order       订单详情（OrderVO.ofDetail）
 * @param {Array}  [params.checkins]  6 节点打卡记录（CheckinVO[]）
 * @param {Array}  [params.statusLogs] 状态流转日志
 * @param {object} [params.review]    订单评价
 * @param {Date|string} [params.generatedAt] 凭证生成时间，默认当前本地时间
 */
export function buildVisitVoucher({
  order,
  checkins = [],
  statusLogs = [],
  review = null,
  generatedAt = new Date()
} = {}) {
  const safeOrder = order || {}
  const safeCheckins = Array.isArray(checkins) ? checkins : []
  const safeLogs = Array.isArray(statusLogs) ? statusLogs : []

  const checkinMap = new Map(safeCheckins.map((item) => [item.node, item]))

  const nodes = CHECKIN_NODE_ORDER.map((nodeKey, index) => {
    const record = checkinMap.get(nodeKey)
    const photos = (Array.isArray(record?.photos) ? record.photos : [])
      .map((u) => sanitizeImageUrl(u))
      .filter(Boolean)
    const hasCoords = Boolean(record?.longitude && record?.latitude)
    return {
      index: index + 1,
      node: nodeKey,
      label: record?.nodeLabel || NODE_LABELS[nodeKey] || nodeKey,
      done: Boolean(record),
      checkinTime: record?.checkinTime ? formatDateTime(record.checkinTime, '') : '',
      address: record?.address || '',
      longitude: record?.longitude || '',
      latitude: record?.latitude || '',
      coordsText: hasCoords ? `${record.longitude}, ${record.latitude}` : '',
      distance: record?.distance ?? null,
      isAbnormal: Boolean(record?.isAbnormal),
      operatorName: record?.operatorName || '',
      photos
    }
  })

  const servicePhotos = (Array.isArray(safeOrder.servicePhotos) ? safeOrder.servicePhotos : [])
    .map((u) => sanitizeImageUrl(u))
    .filter(Boolean)

  const doneCount = nodes.filter((n) => n.done).length
  const coordCount = nodes.filter((n) => n.done && n.coordsText).length
  const normalCoordCount = nodes.filter((n) => n.done && n.coordsText && !n.isAbnormal).length
  const abnormalCount = nodes.filter((n) => n.done && n.isAbnormal).length
  const nodePhotoCount = nodes.reduce((sum, n) => sum + n.photos.length, 0)
  const totalPhotoCount = nodePhotoCount + servicePhotos.length

  let coordSummaryText = '待核验'
  if (abnormalCount > 0) {
    coordSummaryText = `${normalCoordCount} 正常 / ${abnormalCount} 异常`
  } else if (normalCoordCount > 0) {
    coordSummaryText = `${normalCoordCount} 处正常`
  }

  const voucherNo = safeOrder.orderNo
    ? `EV-${safeOrder.orderNo}`
    : `EV-ORDER-${safeOrder.id ?? 'DRAFT'}`

  const digestSeed = [
    safeOrder.orderNo || '',
    safeOrder.status || '',
    safeOrder.visitTime || '',
    safeOrder.serviceSummary || '',
    ...nodes.map((n) => `${n.node}:${n.checkinTime}:${n.coordsText}:${n.photos.length}`)
  ].join('|')

  const generatedTimeText =
    typeof generatedAt === 'string' && generatedAt.trim()
      ? generatedAt.trim()
      : formatLocalDateTime(generatedAt instanceof Date ? generatedAt : new Date())

  const feeText = formatMoney(safeOrder.fee)
  const actualFeeText =
    safeOrder.actualFee != null && safeOrder.actualFee !== ''
      ? formatMoney(safeOrder.actualFee)
      : ''

  return {
    voucherNo,
    digest: computeVoucherDigest(digestSeed),
    generatedAt: generatedTimeText,
    order: {
      id: safeOrder.id ?? null,
      orderNo: safeOrder.orderNo || '—',
      status: safeOrder.status || '',
      statusLabel: safeOrder.statusLabel || safeOrder.status || '—',
      elderName: safeOrder.elderName || '—',
      elderAge: safeOrder.elderAge ?? null,
      companionName: safeOrder.companionName || '暂未接单',
      serviceTypeLabel: safeOrder.serviceTypeLabel || '—',
      hospital: safeOrder.hospital || '',
      department: safeOrder.department || '',
      visitTime: formatDateTime(safeOrder.visitTime, '—'),
      address: safeOrder.address || '—',
      remark: safeOrder.remark || '',
      cancelReason: safeOrder.cancelReason || '',
      feeText,
      actualFeeText: actualFeeText && actualFeeText !== feeText ? actualFeeText : '',
      paymentStatusLabel: safeOrder.paymentStatusLabel || '线上记账 + 线下结算',
      createTime: formatDateTime(safeOrder.createTime, '—'),
      acceptTime: safeOrder.acceptTime ? formatDateTime(safeOrder.acceptTime, '') : '',
      finishTime: safeOrder.finishTime ? formatDateTime(safeOrder.finishTime, '') : '',
      serviceSummary: String(safeOrder.serviceSummary || '').trim()
    },
    stats: {
      doneNodes: doneCount,
      totalNodes: nodes.length,
      coordNodes: coordCount,
      normalCoordNodes: normalCoordCount,
      abnormalNodes: abnormalCount,
      coordSummaryText,
      photoCount: totalPhotoCount
    },
    nodes,
    servicePhotos,
    statusLogs: safeLogs.map((log) => ({
      operateTime: formatDateTime(log.operateTime, '—'),
      statusLabel: log.statusLabel || log.status || '—',
      operatorName: log.operatorName || '',
      remark: log.remark || ''
    })),
    review: review
      ? {
          score: review.score ?? null,
          content: review.content || '',
          createTime: formatDateTime(review.createTime, '—'),
          isValid: review.isValid !== false
        }
      : null,
    disclaimer:
      '本凭证汇总自银龄伴诊平台本次服务节点打卡、坐标及服务小结记录，仅用于过程留痕、家属复盘与服务核验，不构成医疗诊断、处方或用药建议。'
  }
}

const CN_SECTION_INDEX = ['一', '二', '三', '四', '五', '六']

/** 生成独立的 A4 打印 HTML 文档 */
export function buildVoucherPrintHtml(voucher) {
  const o = voucher.order
  const s = voucher.stats

  const hospitalLine = `${escapeHtml(o.hospital)}${o.department ? ` · ${escapeHtml(o.department)}` : ''}`
  const elderLine = `${escapeHtml(o.elderName)}${o.elderAge != null ? `（${escapeHtml(o.elderAge)} 岁）` : ''}`

  const nodeRowsHtml = voucher.nodes
    .map((n) => {
      const badgeClass = !n.done
        ? 'badge--muted'
        : n.isAbnormal
          ? 'badge--warn'
          : 'badge--ok'
      const badgeText = !n.done ? '未打卡' : n.isAbnormal ? '异常打卡' : '已留痕'
      const photosHtml = n.photos.length
        ? `<div class="photo-row">${n.photos
            .map((src, i) => `<img src="${escapeHtml(src)}" alt="${escapeHtml(n.label)}照片${i + 1}" />`)
            .join('')}</div>`
        : ''
      const metaParts = []
      if (n.checkinTime) metaParts.push(`时间：${escapeHtml(n.checkinTime)}`)
      if (n.address) metaParts.push(`地点：${escapeHtml(n.address)}`)
      if (n.coordsText) metaParts.push(`坐标(WGS84)：${escapeHtml(n.coordsText)}`)
      if (n.distance != null) metaParts.push(`距目标点：${escapeHtml(n.distance)} 米`)
      if (n.operatorName) metaParts.push(`记录人：${escapeHtml(n.operatorName)}`)

      return `
        <div class="node-card ${n.done ? 'is-done' : 'is-pending'}">
          <div class="node-head">
            <span class="node-title">${escapeHtml(n.index)}. ${escapeHtml(n.label)}</span>
            <span class="badge ${badgeClass}">${badgeText}</span>
          </div>
          ${
            n.done
              ? `<div class="node-meta">${metaParts.map((m) => `<span>${m}</span>`).join('')}</div>${photosHtml}`
              : '<div class="node-empty">该节点暂无打卡记录</div>'
          }
        </div>
      `
    })
    .join('')

  let secIdx = 3
  const nextSecTitle = (title) => {
    const label = CN_SECTION_INDEX[secIdx] || String(secIdx + 1)
    secIdx += 1
    return `${label}、${title}`
  }

  const servicePhotosHtml = voucher.servicePhotos.length
    ? `<div class="section">
        <h2>${nextSecTitle(`服务现场与取药凭证照片（${voucher.servicePhotos.length} 张）`)}</h2>
        <div class="photo-grid">${voucher.servicePhotos
          .map((src, i) => `<img src="${escapeHtml(src)}" alt="服务凭证照片${i + 1}" />`)
          .join('')}</div>
      </div>`
    : ''

  const reviewHtml = voucher.review
    ? `<div class="section">
        <h2>${nextSecTitle('服务评价记录')}</h2>
        <div class="summary-box">
          <div><strong>${escapeHtml(voucher.review.score ?? '—')} 星</strong> · ${escapeHtml(voucher.review.createTime)}${
            voucher.review.isValid ? '' : '（平台已裁定为无效评价）'
          }</div>
          ${voucher.review.content ? `<div style="margin-top:4px;">${escapeHtml(voucher.review.content)}</div>` : ''}
        </div>
      </div>`
    : ''

  const logsHtml = voucher.statusLogs.length
    ? `<div class="section">
        <h2>${nextSecTitle('订单状态流转记录')}</h2>
        <table class="log-table">
          <thead>
            <tr><th>时间</th><th>状态节点</th><th>操作人</th><th>说明</th></tr>
          </thead>
          <tbody>
            ${voucher.statusLogs
              .map(
                (l) => `<tr>
                  <td>${escapeHtml(l.operateTime)}</td>
                  <td>${escapeHtml(l.statusLabel)}</td>
                  <td>${escapeHtml(l.operatorName || '—')}</td>
                  <td>${escapeHtml(l.remark || '—')}</td>
                </tr>`
              )
              .join('')}
          </tbody>
        </table>
      </div>`
    : ''

  const feeCell = o.actualFeeText
    ? `${escapeHtml(o.feeText)}（实际结算 ${escapeHtml(o.actualFeeText)} · ${escapeHtml(o.paymentStatusLabel)}）`
    : `${escapeHtml(o.feeText)}（${escapeHtml(o.paymentStatusLabel)}）`

  const extraTimeRow =
    o.acceptTime || o.finishTime
      ? `<tr>
          <th>接单时间</th><td>${escapeHtml(o.acceptTime || '—')}</td>
          <th>完成时间</th><td>${escapeHtml(o.finishTime || '—')}</td>
        </tr>`
      : ''

  return `<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8" />
  <title>就医服务过程存证凭证 - ${escapeHtml(o.orderNo)}</title>
  <style>
    @page { size: A4; margin: 14mm; }
    * { box-sizing: border-box; }
    body {
      margin: 0;
      padding: 0;
      font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", "Microsoft YaHei", sans-serif;
      color: #1f2937;
      font-size: 12px;
      line-height: 1.6;
      -webkit-print-color-adjust: exact;
      print-color-adjust: exact;
    }
    .doc { max-width: 780px; margin: 0 auto; }
    .header {
      display: flex;
      justify-content: space-between;
      align-items: flex-start;
      border-bottom: 2px solid #1e3a5f;
      padding-bottom: 10px;
      margin-bottom: 14px;
    }
    .header h1 { margin: 0 0 4px; font-size: 19px; color: #1e3a5f; }
    .sub { color: #4b5563; font-size: 11px; }
    .stamp {
      text-align: right;
      font-size: 11px;
      color: #374151;
    }
    .stamp strong { color: #1e3a5f; font-family: ui-monospace, SFMono-Regular, Menlo, monospace; }
    .stats {
      display: grid;
      grid-template-columns: repeat(3, 1fr);
      gap: 10px;
      margin-bottom: 14px;
    }
    .stat-box {
      border: 1px solid #d1d5db;
      border-radius: 6px;
      padding: 8px 10px;
      background: #f8fafc;
    }
    .stat-label { font-size: 11px; color: #4b5563; }
    .stat-val { font-size: 16px; font-weight: 700; color: #1e3a5f; margin-top: 2px; }
    .section { margin-bottom: 14px; }
    h2 {
      font-size: 13px;
      color: #1e3a5f;
      margin: 0 0 8px;
      padding-left: 8px;
      border-left: 3px solid #1e3a5f;
    }
    table.info-table, table.log-table {
      width: 100%;
      border-collapse: collapse;
      font-size: 12px;
    }
    table.info-table th, table.info-table td,
    table.log-table th, table.log-table td {
      border: 1px solid #d1d5db;
      padding: 6px 8px;
      text-align: left;
      vertical-align: top;
    }
    table.info-table th, table.log-table th {
      background: #f1f5f9;
      color: #334155;
      font-weight: 600;
    }
    table.info-table th { width: 16%; white-space: nowrap; }
    .node-card {
      border: 1px solid #d1d5db;
      border-radius: 6px;
      padding: 8px 10px;
      margin-bottom: 8px;
      break-inside: avoid;
    }
    .node-card.is-pending { background: #fafafa; color: #4b5563; }
    .node-head {
      display: flex;
      justify-content: space-between;
      align-items: center;
      margin-bottom: 4px;
    }
    .node-title { font-weight: 600; font-size: 12.5px; }
    .badge {
      font-size: 10.5px;
      padding: 1px 7px;
      border-radius: 999px;
      font-weight: 600;
    }
    .badge--ok { background: #dcfce7; color: #166534; }
    .badge--warn { background: #fef3c7; color: #92400e; }
    .badge--muted { background: #e5e7eb; color: #4b5563; }
    .node-meta {
      display: flex;
      flex-wrap: wrap;
      gap: 4px 14px;
      font-size: 11.5px;
      color: #374151;
    }
    .node-empty { font-size: 11.5px; color: #6b7280; }
    .photo-row, .photo-grid {
      display: flex;
      flex-wrap: wrap;
      gap: 8px;
      margin-top: 8px;
    }
    .photo-row img, .photo-grid img {
      width: 112px;
      height: 112px;
      object-fit: cover;
      border: 1px solid #d1d5db;
      border-radius: 4px;
    }
    .summary-box {
      border: 1px solid #cbd5e1;
      border-radius: 6px;
      padding: 10px 12px;
      background: #f8fafc;
      white-space: pre-wrap;
      break-inside: avoid;
    }
    .footer {
      margin-top: 16px;
      padding-top: 10px;
      border-top: 1px dashed #9ca3af;
      font-size: 11px;
      color: #4b5563;
      break-inside: avoid;
    }
    .sign-row {
      display: flex;
      justify-content: space-between;
      margin-top: 10px;
      color: #374151;
    }
  </style>
</head>
<body>
  <div class="doc">
    <div class="header">
      <div>
        <h1>银龄伴诊 · 一次就医服务过程存证凭证</h1>
        <div class="sub">订单状态：${escapeHtml(o.statusLabel)} · 生成时间：${escapeHtml(voucher.generatedAt)}</div>
      </div>
      <div class="stamp">
        <div>凭证编号：<strong>${escapeHtml(voucher.voucherNo)}</strong></div>
        <div>摘要指纹：<strong>${escapeHtml(voucher.digest)}</strong></div>
      </div>
    </div>

    <div class="stats">
      <div class="stat-box">
        <div class="stat-label">节点留痕进度</div>
        <div class="stat-val">${s.doneNodes} / ${s.totalNodes} 节点</div>
      </div>
      <div class="stat-box">
        <div class="stat-label">现场照片留存</div>
        <div class="stat-val">${s.photoCount} 张</div>
      </div>
      <div class="stat-box">
        <div class="stat-label">坐标核验状态</div>
        <div class="stat-val">${escapeHtml(s.coordSummaryText)}</div>
      </div>
    </div>

    <div class="section">
      <h2>一、就诊与订单基本信息</h2>
      <table class="info-table">
        <tbody>
          <tr>
            <th>订单编号</th><td>${escapeHtml(o.orderNo)}</td>
            <th>就诊人</th><td>${elderLine}</td>
          </tr>
          <tr>
            <th>服务类型</th><td>${escapeHtml(o.serviceTypeLabel)}</td>
            <th>接单陪诊员</th><td>${escapeHtml(o.companionName)}</td>
          </tr>
          ${
            o.hospital
              ? `<tr><th>就诊医院</th><td>${hospitalLine}</td><th>就诊时间</th><td>${escapeHtml(o.visitTime)}</td></tr>`
              : `<tr><th>预约时间</th><td colspan="3">${escapeHtml(o.visitTime)}</td></tr>`
          }
          <tr>
            <th>服务地址</th><td colspan="3">${escapeHtml(o.address)}</td>
          </tr>
          <tr>
            <th>服务费用</th><td>${feeCell}</td>
            <th>下单时间</th><td>${escapeHtml(o.createTime)}</td>
          </tr>
          ${extraTimeRow}
          ${
            o.remark
              ? `<tr><th>家属备注</th><td colspan="3">${escapeHtml(o.remark)}</td></tr>`
              : ''
          }
          ${
            o.cancelReason
              ? `<tr><th>取消原因</th><td colspan="3">${escapeHtml(o.cancelReason)}</td></tr>`
              : ''
          }
        </tbody>
      </table>
    </div>

    <div class="section">
      <h2>二、服务过程节点时间轴与坐标留痕</h2>
      ${nodeRowsHtml}
    </div>

    <div class="section">
      <h2>三、医嘱转述与服务小结</h2>
      <div class="summary-box">${
        o.serviceSummary
          ? escapeHtml(o.serviceSummary)
          : '暂无服务小结记录（服务完成后由陪诊员补充提交）。'
      }</div>
    </div>

    ${servicePhotosHtml}
    ${reviewHtml}
    ${logsHtml}

    <div class="footer">
      <div>免责声明：${escapeHtml(voucher.disclaimer)}</div>
      <div class="sign-row">
        <span>存证来源：银龄伴诊服务留痕系统</span>
        <span>核验签字：________________</span>
      </div>
    </div>
  </div>
</body>
</html>`
}

/**
 * 通过隐藏 iframe 触发独立 A4 打印 / 导出 PDF，避免 SPA 布局和弹窗遮罩干扰打印效果。
 * 使用 afterprint 事件安全清理 iframe（并保留 60 秒兜底），兼容 Safari 异步打印预览。
 */
export function printVisitVoucher(voucher) {
  // 先清理可能残留的旧打印 iframe
  document.querySelectorAll(`iframe[${PRINT_IFRAME_ATTR}="1"]`).forEach((el) => {
    if (el.parentNode) el.parentNode.removeChild(el)
  })

  const html = buildVoucherPrintHtml(voucher)
  const iframe = document.createElement('iframe')
  iframe.setAttribute('aria-hidden', 'true')
  iframe.setAttribute(PRINT_IFRAME_ATTR, '1')
  iframe.style.position = 'fixed'
  iframe.style.right = '0'
  iframe.style.bottom = '0'
  iframe.style.width = '0'
  iframe.style.height = '0'
  iframe.style.border = '0'
  document.body.appendChild(iframe)

  let fallbackTimer = null
  const cleanup = () => {
    if (fallbackTimer != null) {
      window.clearTimeout(fallbackTimer)
      fallbackTimer = null
    }
    if (iframe.parentNode) {
      iframe.parentNode.removeChild(iframe)
    }
  }

  const win = iframe.contentWindow
  const doc = win?.document
  if (!doc || !win) {
    cleanup()
    return false
  }

  doc.open()
  doc.write(html)
  doc.close()

  const triggerPrint = () => {
    if (typeof win.addEventListener === 'function') {
      win.addEventListener('afterprint', cleanup, { once: true })
    }
    fallbackTimer = window.setTimeout(cleanup, PRINT_CLEANUP_FALLBACK_MS)
    win.focus()
    win.print()
  }

  const imgs = Array.from(doc.querySelectorAll('img'))
  if (!imgs.length) {
    window.setTimeout(triggerPrint, 60)
    return true
  }

  let settled = false
  let pending = imgs.length
  const finishOne = () => {
    pending -= 1
    if (pending <= 0 && !settled) {
      settled = true
      triggerPrint()
    }
  }

  imgs.forEach((img) => {
    if (img.complete) {
      finishOne()
    } else {
      img.addEventListener('load', finishOne, { once: true })
      img.addEventListener('error', finishOne, { once: true })
    }
  })

  // 最长等待 2.5 秒，防止单张失效图片阻塞打印弹窗
  window.setTimeout(() => {
    if (!settled) {
      settled = true
      triggerPrint()
    }
  }, 2500)

  return true
}
