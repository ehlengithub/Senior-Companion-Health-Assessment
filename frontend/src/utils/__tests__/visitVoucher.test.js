import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import {
  buildVisitVoucher,
  buildVoucherPrintHtml,
  computeVoucherDigest,
  escapeHtml,
  formatLocalDateTime,
  sanitizeImageUrl,
  printVisitVoucher
} from '@/utils/visitVoucher'

describe('visitVoucher 工具函数', () => {
  it('formatLocalDateTime 按本地时区输出 yyyy-MM-dd HH:mm:ss 且不含 T/Z', () => {
    const sample = new Date(2026, 11, 1, 9, 5, 7)
    const formatted = formatLocalDateTime(sample)
    expect(formatted).toBe('2026-12-01 09:05:07')
    expect(formatted).not.toContain('T')
    expect(formatted).not.toContain('Z')
  })

  it('escapeHtml 正确转义特殊字符防 XSS', () => {
    expect(escapeHtml('<script>alert("x")</script>&\'')).toBe(
      '&lt;script&gt;alert(&quot;x&quot;)&lt;/script&gt;&amp;&#39;'
    )
  })

  it('sanitizeImageUrl 过滤非法协议并保留合法图片链接', () => {
    expect(sanitizeImageUrl('https://cdn.example.com/a.jpg')).toBe('https://cdn.example.com/a.jpg')
    expect(sanitizeImageUrl('/uploads/checkin/1.png')).toBe('/uploads/checkin/1.png')
    expect(sanitizeImageUrl('data:image/png;base64,AAA')).toBe('data:image/png;base64,AAA')
    expect(sanitizeImageUrl('javascript:alert(1)')).toBe('')
    expect(sanitizeImageUrl('')).toBe('')
  })

  it('computeVoucherDigest 具有确定性且不同内容产生不同指纹', () => {
    const a = computeVoucherDigest('NL20260915000001|COMPLETED|110.33,20.03')
    const b = computeVoucherDigest('NL20260915000001|COMPLETED|110.33,20.03')
    const c = computeVoucherDigest('NL20260915000001|COMPLETED|110.34,20.03')
    expect(a).toBe(b)
    expect(a).not.toBe(c)
    expect(a).toMatch(/^[0-9A-F]{8}-[0-9A-F]{8}$/)
  })

  it('buildVisitVoucher 正确汇总订单、6节点打卡、照片、坐标核验口径、评价与时间格式', () => {
    const voucher = buildVisitVoucher({
      order: {
        id: 1001,
        orderNo: 'NL202612010001',
        status: 'REVIEWED',
        statusLabel: '已评价',
        elderName: '张德海',
        elderAge: 82,
        companionName: '李建军',
        serviceTypeLabel: '半天陪诊',
        hospital: '海南省人民医院',
        department: '心血管内科',
        visitTime: '2026-12-01 09:00:00',
        address: '海口市秀英区秀华路19号',
        fee: '128.00',
        actualFee: '138.00',
        paymentStatusLabel: '已线下结算',
        createTime: '2026-11-30 18:00:00',
        acceptTime: '2026-11-30 18:10:00',
        finishTime: '2026-12-01 12:30:00',
        serviceSummary: '全程陪同完成心内科复诊并取药。',
        servicePhotos: ['/uploads/order/s1.jpg', 'javascript:bad']
      },
      checkins: [
        {
          node: 'DEPART',
          nodeLabel: '陪诊员已出发',
          checkinTime: '2026-12-01 08:15:00',
          longitude: '110.331200',
          latitude: '20.031500',
          address: '出发点',
          distance: 50,
          isAbnormal: false,
          operatorName: '李*',
          photos: ['/uploads/checkin/c1.jpg']
        },
        {
          node: 'ARRIVE',
          nodeLabel: '已到达医院',
          checkinTime: '2026-12-01 08:50:00',
          longitude: '110.286100',
          latitude: '20.011200',
          address: '医院门诊大楼',
          distance: 800,
          isAbnormal: true,
          operatorName: '李*',
          photos: []
        }
      ],
      statusLogs: [
        {
          operateTime: '2026-11-30 18:00:00',
          statusLabel: '待接单',
          operatorName: '家属',
          remark: '下单成功'
        }
      ],
      review: {
        score: 5,
        content: '非常耐心细心',
        createTime: '2026-12-01 13:00:00',
        isValid: true
      }
    })

    expect(voucher.voucherNo).toBe('EV-NL202612010001')
    expect(voucher.generatedAt).toMatch(/^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$/)
    expect(voucher.generatedAt).not.toContain('T')
    expect(voucher.generatedAt).not.toContain('Z')
    expect(voucher.nodes).toHaveLength(6)
    expect(voucher.stats.doneNodes).toBe(2)
    expect(voucher.stats.normalCoordNodes).toBe(1)
    expect(voucher.stats.abnormalNodes).toBe(1)
    expect(voucher.stats.coordSummaryText).toBe('1 正常 / 1 异常')
    expect(voucher.stats.photoCount).toBe(2)
    expect(voucher.order.actualFeeText).toBe('¥138.00')
    expect(voucher.order.acceptTime).toBe('11-30 18:10')
    expect(voucher.order.finishTime).toBe('12-01 12:30')
    expect(voucher.review?.score).toBe(5)
    expect(voucher.servicePhotos).toEqual(['/uploads/order/s1.jpg'])
    expect(voucher.disclaimer).toContain('不构成医疗诊断')
  })

  it('0 打卡时坐标核验显示待核验，全正常打卡时显示 N 处正常', () => {
    const empty = buildVisitVoucher({ order: { orderNo: 'NL000' } })
    expect(empty.stats.coordSummaryText).toBe('待核验')

    const normal = buildVisitVoucher({
      order: { orderNo: 'NL001' },
      checkins: [
        {
          node: 'DEPART',
          checkinTime: '2026-12-01 08:15:00',
          longitude: '110.331200',
          latitude: '20.031500',
          isAbnormal: false
        }
      ]
    })
    expect(normal.stats.coordSummaryText).toBe('1 处正常')
  })

  it('buildVoucherPrintHtml 转义危险字符并支持代办单/评价/实际结算/取消原因', () => {
    const voucher = buildVisitVoucher({
      order: {
        id: 1002,
        orderNo: 'NL202612010002',
        statusLabel: '已取消',
        elderName: '<b>王奶奶</b>',
        fee: '98.00',
        actualFee: '88.00',
        cancelReason: '临时改期',
        serviceSummary: '已按医院流程完成检查<script>evil()</script>'
      },
      review: {
        score: 4,
        content: '沟通顺畅',
        createTime: '2026-12-01 15:00:00',
        isValid: false
      },
      generatedAt: '2026-12-01 20:05:00'
    })

    const html = buildVoucherPrintHtml(voucher)
    expect(html).toContain('银龄伴诊 · 一次就医服务过程存证凭证')
    expect(html).toContain('EV-NL202612010002')
    expect(html).toContain('&lt;b&gt;王奶奶&lt;/b&gt;')
    expect(html).not.toContain('<script>evil()</script>')
    // 代办单无医院时不渲染「就诊医院」标签
    expect(html).not.toContain('<th>就诊医院</th>')
    expect(html).toContain('<th>预约时间</th>')
    expect(html).toContain('实际结算 ¥88.00')
    expect(html).toContain('临时改期')
    expect(html).toContain('服务评价记录')
    expect(html).toContain('平台已裁定为无效评价')
  })

  describe('printVisitVoucher iframe 打印触发与 afterprint 清理', () => {
    beforeEach(() => {
      vi.useFakeTimers()
    })

    afterEach(() => {
      vi.useRealTimers()
      document.body.innerHTML = ''
    })

    it('无图片时创建隐藏 iframe，触发 print 并在 afterprint 事件后立即清理', () => {
      const voucher = buildVisitVoucher({
        order: { id: 1003, orderNo: 'NL202612010003', statusLabel: '已完成' },
        generatedAt: '2026-12-01 20:10:00'
      })

      const ok = printVisitVoucher(voucher)
      expect(ok).toBe(true)

      const iframe = document.querySelector('iframe[data-voucher-print="1"]')
      expect(iframe).not.toBeNull()

      const printSpy = vi.fn()
      const focusSpy = vi.fn()
      iframe.contentWindow.print = printSpy
      iframe.contentWindow.focus = focusSpy

      vi.advanceTimersByTime(100)
      expect(focusSpy).toHaveBeenCalledTimes(1)
      expect(printSpy).toHaveBeenCalledTimes(1)

      // 1 秒内不提前销毁，保障 Safari 异步预览
      vi.advanceTimersByTime(1500)
      expect(document.querySelector('iframe[data-voucher-print="1"]')).not.toBeNull()

      // 触发 afterprint 后立即清理
      iframe.contentWindow.dispatchEvent(new Event('afterprint'))
      expect(document.querySelector('iframe[data-voucher-print="1"]')).toBeNull()
    })

    it('含图片时等待图片 load/error 后触发打印', () => {
      const voucher = buildVisitVoucher({
        order: {
          id: 1004,
          orderNo: 'NL202612010004',
          statusLabel: '已完成',
          servicePhotos: ['/uploads/a.jpg']
        },
        generatedAt: '2026-12-01 20:12:00'
      })

      const ok = printVisitVoucher(voucher)
      expect(ok).toBe(true)

      const iframe = document.querySelector('iframe[data-voucher-print="1"]')
      const printSpy = vi.fn()
      iframe.contentWindow.print = printSpy
      iframe.contentWindow.focus = vi.fn()

      const img = iframe.contentWindow.document.querySelector('img')
      expect(img).not.toBeNull()
      img.dispatchEvent(new Event('error'))

      expect(printSpy).toHaveBeenCalledTimes(1)
    })
  })
})
