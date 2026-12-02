import { defineStore } from 'pinia'

/**
 * 下单草稿（M4 · 三步流程的跨页状态）。
 *
 * 为什么用 store 而不是路由 query：
 *   下单要传递的不止「老人 ID」，还有医院名称、地址、经纬度、科室、就诊时间。
 *   全部塞进 query 会得到一个又长又难读的地址栏，而且中文与坐标混在里面
 *   一旦被用户复制分享出去，等于把一单半成品发给别人。
 *
 * ⚠️ 草稿**只存前端表单值，不存任何敏感信息**（无身份证、无手机号明文），
 *    因此放 Pinia 内存即可，不落 localStorage —— 老人/家属共用手机时，
 *    上一个用户的半成品订单不该出现在下一个人的页面上。
 *
 * 生命周期：step1 写入 elderId → step2 写入医院/科室/时间 → step3 提交成功后 `reset()`。
 */
export const useOrderDraftStore = defineStore('orderDraft', {
  state: () => ({
    /** 就诊老人档案 ID */
    elderId: null,
    /**
     * 服务商品（ADR-0025）：`{ id, skuCode, name, durationMinutes, requiresDepartment, requiresHospital }`。
     *
     * 存整条快照而不只是 id：step2 要据 `requiresDepartment` 决定是否渲染科室选择器，
     * 再回头查一次接口会让「进 step2 时闪一下科室选择器再消失」。
     */
    serviceSku: null,
    /** 就诊老人姓名（仅用于确认页展示，来自列表的脱敏值） */
    elderName: '',
    /** 医院：{ name, address, longitude, latitude } */
    hospital: null,
    /** 就诊科室 */
    department: '',
    /** 就诊时间，格式 yyyy-MM-dd HH:mm:ss（后端 OrderCreateDTO.visitTime 的口径） */
    visitTime: '',
    /** 家属备注 */
    remark: '',
    /**
     * 没有医院时的服务地址（ADR-0025：只有「代送资料」会走到这里）。
     *
     * step2 在 `requiresHospital=false` 时用它，而不是让 `hospital.address` 变成空 ——
     * `address` 是后端必填，且它还承载打卡距离校验的语义。
     */
    addressFallback: ''
  }),

  getters: {
    /**
     * 三步是否都填完了 —— 提交前的最后一道前端闸门。
     *
     * ADR-0025：`department` 只在 SKU 要求时才必填，否则代办单永远填不完整。
     */
    isComplete: (s) => {
      if (!s.elderId || !s.serviceSku?.id || !s.visitTime) return false
      // 需要医院的 SKU 必须有医院；不需要的（代送资料）用服务地址顶替
      const hasPlace = s.serviceSku.requiresHospital
        ? !!s.hospital?.name
        : !!(s.hospital?.address || s.addressFallback)
      if (!hasPlace) return false
      if (s.serviceSku.requiresDepartment && !s.department) return false
      return true
    }
  },

  actions: {
    setElder(elderId, elderName = '') {
      this.elderId = elderId
      this.elderName = elderName
    },

    /**
     * 设置服务类型。切到不同的 SKU 时清掉科室 —— 代办类没有科室，
     * 留着上一个 SKU 选的值会把它当成「用户填过」提交上去。
     */
    setServiceSku(sku) {
      const changed = (this.serviceSku?.id || null) !== (sku?.id || null)
      this.serviceSku = sku || null
      if (changed) {
        this.department = ''
        // 切到不需要医院的 SKU（代送资料）时，上一次陪诊选的医院必须清掉 ——
        // 否则 step2/step3 会把旧医院地址当成这次的服务地址提交（ADR-0025）
        if (this.serviceSku && this.serviceSku.requiresHospital === false) {
          this.hospital = null
        }
      }
    },

    /**
     * 设置医院与就诊时间。
     * @param {{name:string,address:string,longitude:string,latitude:string}} hospital
     * @param {string} department
     * @param {string} visitTime yyyy-MM-dd HH:mm:ss
     */
    setVisit(hospital, department, visitTime) {
      this.hospital = hospital
      this.department = department
      this.visitTime = visitTime
    },

    /** 服务地址（无医院时使用）；传空即清空 */
    setAddressFallback(address) {
      this.addressFallback = address || ''
    },

    setRemark(remark) {
      this.remark = remark
    },

    /** 提交成功或用户放弃流程时调用，避免下一次下单带出上一次的残留值 */
    reset() {
      this.elderId = null
      this.elderName = ''
      this.serviceSku = null
      this.hospital = null
      this.department = ''
      this.visitTime = ''
      this.remark = ''
      this.addressFallback = ''
    }
  }
})
