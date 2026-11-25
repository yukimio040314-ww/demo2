<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { Plus, Refresh } from '@element-plus/icons-vue'
import { useRouter } from 'vue-router'
import http from '../api/http'
import { handleProductImageError, resolveProductImage } from '../utils/productImages'

const router = useRouter()
const role = ref(localStorage.getItem('mall_role') || 'BUYER')
const isAdmin = computed(() => role.value === 'ADMIN')
const isSeller = computed(() => role.value === 'SELLER')

const stats = ref<any>({})
const users = ref<any[]>([])
const products = ref<any[]>([])
const orders = ref<any[]>([])
const afterSales = ref<any[]>([])
const loading = ref(false)
const activeTab = ref('products')
const auditLogs = ref<any[]>([])
const auditReport = ref<any>()
const invoices = ref<any[]>([])
const knowledgeList = ref<any[]>([])
const knowledgeTotal = ref(0)
const knowledgeVisible = ref(false)
const knowledgeSaving = ref(false)
const knowledgeForm = reactive({ id: undefined as number | undefined, title: '', category: '售后', content: '', keywords: '', priority: 0 })
const coupons = ref<any[]>([])
/** 三张数据表各自分页：只请求当前页，切换页码不重拉整表 */
const pager = reactive({
  products: { page: 1, size: 10, total: 0 },
  orders: { page: 1, size: 10, total: 0 },
  users: { page: 1, size: 10, total: 0 }
})
const shops = ref<any[]>([])
const shopPager = reactive({ page: 1, size: 10, total: 0 })
const couponDialogVisible = ref(false)
const couponSaving = ref(false)
const couponForm = reactive({ name: '', thresholdAmount: 99, discountAmount: 10, totalQuantity: 100, perUserLimit: 1, startAt: '', endAt: '' })

const productFormRef = ref<FormInstance>()
const productDialogVisible = ref(false)
const productSaving = ref(false)
const editingProductId = ref<number>()
const productForm = reactive({ name: '', categoryId: 1, brand: '', description: '', mainImage: '', price: 0, stock: 0 })
const categories = [{ id: 1, name: '数码科技' }, { id: 2, name: '家居生活' }, { id: 3, name: '服饰出行' }]
const productRules: FormRules = {
  name: [{ required: true, message: '请输入商品名称', trigger: 'blur' }, { max: 128, message: '商品名称不能超过 128 个字符', trigger: 'blur' }],
  categoryId: [{ required: true, message: '请选择商品分类', trigger: 'change' }],
  price: [{ required: true, type: 'number', min: 0.01, message: '请输入有效价格', trigger: 'change' }],
  stock: [{ required: true, type: 'number', min: 0, message: '库存不能小于 0', trigger: 'change' }]
}
const roleLabel: Record<string, string> = { ADMIN: '管理员', SELLER: '商家', BUYER: '买家' }
const statusLabel: Record<string, string> = { PENDING_PAYMENT: '待付款', PAID: '待发货', SHIPPED: '待收货', COMPLETED: '已完成', CANCELLED: '已取消' }
const afterSaleType: Record<string, string> = { REFUND: '仅退款', RETURN: '退货退款', EXCHANGE: '换货' }

const kpis = computed(() => isAdmin.value ? [
  { label: '平台用户', value: stats.value.users ?? 0, note: `其中商家 ${stats.value.sellers ?? 0} 位` },
  { label: '在架商品', value: stats.value.products ?? 0, note: '含待审核商品' },
  { label: '累计订单', value: stats.value.orders ?? 0, note: '全部状态订单' },
  { label: '成交金额', value: `¥${Number(stats.value.revenue ?? 0).toLocaleString()}`, note: '已支付订单合计' }
] : [
  { label: '我的商品', value: stats.value.products ?? 0, note: `在架 ${stats.value.onlineProducts ?? 0} 件` },
  { label: '待发货订单', value: stats.value.pendingOrders ?? 0, note: '需在 48 小时内处理' },
  { label: '已发货订单', value: stats.value.shippedOrders ?? 0, note: '等待买家确认收货' },
  { label: '待处理售后', value: afterSales.value.length, note: '审核通过后退款' }
])

function money(value: any) {
  const [int, dec = '00'] = Number(value || 0).toFixed(2).split('.')
  return { int: int.replace(/\B(?=(\d{3})+(?!\d))/g, ','), dec }
}
/* 经营分析：后端已把最近 7 天补齐，这里只按当周最大值换算柱高 */
const analytics = computed(() => stats.value.analytics || null)
const trendPeak = computed(() => Math.max(1, ...(analytics.value?.salesTrend || []).map((day: any) => Number(day.amount) || 0)))
function barHeight(amount: any) {
  const ratio = (Number(amount) || 0) / trendPeak.value
  return `${ratio <= 0 ? 3 : Math.max(8, Math.round(ratio * 100))}%`
}
function formatTime(value?: string) { return value ? String(value).replace('T', ' ').slice(0, 16) : '—' }
function productImage(product: any) { return resolveProductImage({ ...product, mainImage: product?.mainImage }) }

async function loadProducts() {
  const response = await http.get(isAdmin.value ? '/admin/products' : '/products/seller/mine',
    { params: { page: pager.products.page, size: pager.products.size } })
  products.value = response.data?.data?.records || []
  pager.products.total = Number(response.data?.data?.total || 0)
}
async function loadOrders() {
  const response = await http.get(isAdmin.value ? '/admin/orders' : '/seller/orders',
    { params: { page: pager.orders.page, size: pager.orders.size } })
  orders.value = response.data?.data?.records || []
  pager.orders.total = Number(response.data?.data?.total || 0)
}
async function loadUsers() {
  const response = await http.get('/admin/users', { params: { page: pager.users.page, size: pager.users.size } })
  users.value = response.data?.data?.records || []
  pager.users.total = Number(response.data?.data?.total || 0)
}
/** 售后列表一次最多几十条，保持整表返回；退款单号由后端一并回填 */
async function loadAfterSales() {
  const response = await http.get('/after-sales/review')
  afterSales.value = response.data?.data || []
}
async function loadShops() {
  const response = await http.get('/admin/shops', { params: { page: shopPager.page, size: shopPager.size } })
  shops.value = response.data?.data?.records || []
  shopPager.total = Number(response.data?.data?.total || 0)
}
/** 开店审核：通过后账号角色会变成商家，用户表要一起刷新。 */
async function auditShop(item: any, approved: boolean) {
  try {
    let remark = '审核通过'
    if (!approved) {
      const { value } = await ElMessageBox.prompt('请填写拒绝原因', '拒绝开店申请', { inputPattern: /\S+/, inputErrorMessage: '请输入原因' })
      remark = value
    }
    await http.post(`/admin/shops/${item.id}/audit`, null, { params: { approved, remark } })
    ElMessage.success(approved ? '已通过，该账号已升级为商家' : '已拒绝')
    await loadShops()
    if (approved) await loadUsers()
  } catch (error: any) {
    if (error !== 'cancel' && error !== 'close') ElMessage.error(error.message || '审核失败')
  }
}
async function changePage(kind: 'products' | 'orders' | 'users', page: number) {
  pager[kind].page = page
  if (kind === 'products') await loadProducts()
  else if (kind === 'orders') await loadOrders()
  else await loadUsers()
}

async function load() {
  loading.value = true
  try {
    const dashboard = await http.get(isAdmin.value ? '/admin/dashboard' : '/seller/dashboard')
    stats.value = dashboard.data?.data || {}
    if (isAdmin.value) {
      await Promise.all([loadProducts(), loadOrders(), loadUsers(), loadAfterSales(), loadShops()])
      const [auditResponse, invoiceResponse, knowledgeResponse] = await Promise.all([
        http.get('/admin/audit-logs', { params: { page: 1, size: 30 } }),
        http.get('/invoices'),
        http.get('/admin/knowledge/articles', { params: { page: 1, size: 50 } })
      ])
      auditLogs.value = auditResponse.data?.data?.records || []
      invoices.value = invoiceResponse.data?.data || []
      knowledgeList.value = knowledgeResponse.data?.data?.records || []
      knowledgeTotal.value = knowledgeResponse.data?.data?.total || 0
    } else {
      await Promise.all([loadProducts(), loadOrders(), loadAfterSales()])
      const couponResponse = await http.get('/seller/coupons')
      coupons.value = couponResponse.data?.data || []
    }
  } catch (error: any) {
    ElMessage.error(error.message || '工作台加载失败')
  } finally { loading.value = false }
}
async function updateRole(user: any, value: string) {
  try { await http.put(`/admin/users/${user.id}/role`, { role: value }); user.role = value; ElMessage.success('身份已更新') }
  catch (error: any) { ElMessage.error(error.message || '身份更新失败') }
}
async function toggleUser(user: any) {
  try {
    const value = user.status === 1 ? 0 : 1
    await http.put(`/admin/users/${user.id}/status`, null, { params: { value } })
    user.status = value
    ElMessage.success(value === 1 ? '账号已启用' : '账号已停用')
  } catch (error: any) { ElMessage.error(error.message || '账号状态更新失败') }
}
async function auditProduct(product: any) {
  try {
    const value = product.status === 1 ? 0 : 1
    await http.put(`/admin/products/${product.id}/status`, null, { params: { value } })
    product.status = value
    ElMessage.success(value === 1 ? '商品已上架' : '商品已下架')
  } catch (error: any) { ElMessage.error(error.message || '商品审核失败') }
}
function openProduct(product?: any) {
  editingProductId.value = product?.id
  Object.assign(productForm, {
    name: product?.name || '', categoryId: product?.categoryId || 1, brand: product?.brand || '',
    description: product?.description || '', mainImage: product?.mainImage || '',
    price: product ? Number(product.price) : 0, stock: product?.stock ?? 0
  })
  productDialogVisible.value = true
}
async function saveProduct() {
  if (!productFormRef.value || !(await productFormRef.value.validate().catch(() => false))) return
  productSaving.value = true
  try {
    await http.post('/products', { ...productForm, price: Number(productForm.price), stock: Number(productForm.stock) }, { params: editingProductId.value ? { id: editingProductId.value } : {} })
    productDialogVisible.value = false
    await load()
    ElMessage.success(editingProductId.value ? '商品信息已更新' : '商品已创建，请继续上架')
  } catch (error: any) { ElMessage.error(error.message || '商品保存失败') } finally { productSaving.value = false }
}
async function toggleProductStatus(product: any) {
  try {
    const value = product.status === 1 ? 0 : 1
    await http.put(`/products/${product.id}/status`, null, { params: { value } })
    product.status = value
    ElMessage.success(value === 1 ? '商品已上架' : '商品已下架')
  } catch (error: any) { ElMessage.error(error.message || '商品状态更新失败') }
}
async function ship(order: any) {
  try {
    const response = await http.post(`/seller/orders/${order.id}/ship`)
    order.status = 'SHIPPED'
    // 发货接口返回生成的运单号，直接带到列表上，商家不用再查一次
    order.trackingNo = response.data?.data?.trackingNo || null
    ElMessage.success(order.trackingNo ? `已发货，运单号 ${order.trackingNo}` : '订单已发货')
  } catch (error: any) { ElMessage.error(error.message || '发货失败') }
}
async function auditAfterSale(item: any, approved: boolean) {
  try {
    await http.post(`/after-sales/${item.id}/audit`, null, { params: { approved, remark: approved ? '审核通过' : '审核拒绝' } })
    ElMessage.success('售后审核完成')
    // 通过后重新拉取，列表上直接带出这次生成的退款单号
    await loadAfterSales()
  } catch (error: any) { ElMessage.error(error.message || '售后审核失败') }
}
/** 发票：开具 / 驳回 / 红冲 */
async function issueInvoice(invoice: any) {
  try {
    const response = await http.post(`/invoices/${invoice.id}/issue`)
    Object.assign(invoice, response.data?.data || {})
    ElMessage.success('发票已开具')
  } catch (error: any) { ElMessage.error(error.message || '开具失败') }
}
async function rejectInvoice(invoice: any) {
  try {
    const { value } = await ElMessageBox.prompt('请填写驳回原因', '驳回开票', { inputPattern: /\S+/, inputErrorMessage: '请输入原因' })
    const response = await http.post(`/invoices/${invoice.id}/reject`, { reason: value })
    Object.assign(invoice, response.data?.data || {})
    ElMessage.success('已驳回')
  } catch (error: any) { if (error !== 'cancel' && error !== 'close') ElMessage.error(error.message || '操作失败') }
}
async function voidInvoice(invoice: any) {
  try {
    const { value } = await ElMessageBox.prompt('请填写红冲原因', '红冲发票', { inputPattern: /\S+/, inputErrorMessage: '请输入原因' })
    const response = await http.post(`/invoices/${invoice.id}/void`, { reason: value })
    Object.assign(invoice, response.data?.data || {})
    ElMessage.success('已红冲')
  } catch (error: any) { if (error !== 'cancel' && error !== 'close') ElMessage.error(error.message || '操作失败') }
}
/** 审计链完整性校验 */
async function verifyChain() {
  try {
    const response = await http.get('/admin/audit-logs/verify')
    auditReport.value = response.data?.data
    if (auditReport.value?.valid) ElMessage.success('审计链校验通过')
    else ElMessage.error(auditReport.value?.message || '审计链校验失败')
  } catch (error: any) { ElMessage.error(error.message || '校验失败') }
}
function moneyOf(value: any) { return money(value) }
function auditTime(value?: string) { return value ? String(value).replace('T', ' ').slice(0, 19) : '—' }
/** 优惠券：发券与上下架 */
function openCoupon() {
  const now = new Date()
  const pad = (value: number) => String(value).padStart(2, '0')
  const toInput = (date: Date) => `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}:00`
  Object.assign(couponForm, {
    name: '', thresholdAmount: 99, discountAmount: 10, totalQuantity: 100, perUserLimit: 1,
    startAt: toInput(now), endAt: toInput(new Date(now.getTime() + 30 * 24 * 3600 * 1000))
  })
  couponDialogVisible.value = true
}
async function saveCoupon() {
  if (!couponForm.name.trim()) { ElMessage.warning('请填写券名称'); return }
  if (Number(couponForm.discountAmount) > Number(couponForm.thresholdAmount)) { ElMessage.warning('优惠金额不能大于使用门槛'); return }
  couponSaving.value = true
  try {
    const response = await http.post('/seller/coupons', {
      name: couponForm.name.trim(),
      thresholdAmount: Number(couponForm.thresholdAmount),
      discountAmount: Number(couponForm.discountAmount),
      totalQuantity: Number(couponForm.totalQuantity),
      perUserLimit: Number(couponForm.perUserLimit),
      startAt: couponForm.startAt,
      endAt: couponForm.endAt
    })
    coupons.value.unshift(response.data?.data)
    couponDialogVisible.value = false
    ElMessage.success('优惠券已发布')
  } catch (error: any) { ElMessage.error(error.message || '发布失败') } finally { couponSaving.value = false }
}
async function toggleCoupon(coupon: any) {
  try {
    const value = coupon.onSale ? 0 : 1
    await http.put(`/seller/coupons/${coupon.id}/status`, null, { params: { value } })
    coupon.onSale = value === 1
    ElMessage.success(value === 1 ? '券已启用' : '券已停用')
  } catch (error: any) { ElMessage.error(error.message || '操作失败') }
}
async function deleteCoupon(coupon: any) {
  const claimed = Number(coupon.claimedQuantity || 0)
  const tip = claimed > 0
    ? `「${coupon.name}」已被领取 ${claimed} 张。删除后不再对外发放，已领取的券仍可使用至过期；如需立即作废请改用「停用」。`
    : `确定删除「${coupon.name}」？该券尚未被领取，删除后不可恢复。`
  try {
    await ElMessageBox.confirm(tip, '删除优惠券', {
      type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消'
    })
  } catch { return }
  try {
    const response = await http.delete(`/seller/coupons/${coupon.id}`)
    const mode = response.data?.data?.mode
    coupons.value = coupons.value.filter(item => item.id !== coupon.id)
    ElMessage.success(mode === 'HIDDEN' ? '券已隐藏，已领取的券仍可继续使用' : '优惠券已删除')
  } catch (error: any) { ElMessage.error(error.message || '删除失败') }
}
/* ---------------- 商品评价 ---------------- */
const reviewList = ref<any[]>([])
/** 卖家待回复数量：单独取接口，不受列表分页影响。 */
const pendingReplyCount = ref(0)
const reviewReplyVisible = ref(false)
const reviewReplyTarget = ref<any>()
const reviewReplyContent = ref('')

async function loadReviews() {
  const url = isAdmin.value ? '/admin/reviews' : '/seller/reviews'
  try {
    const response = await http.get(url, { params: { page: 1, size: 50 } })
    reviewList.value = response.data?.data?.records || []
  } catch {
    reviewList.value = []
  }
  if (isSeller.value) {
    try {
      pendingReplyCount.value = (await http.get('/seller/reviews/pending-reply')).data?.data || 0
    } catch {
      pendingReplyCount.value = 0
    }
  }
}

function openKnowledge(item?: any) {
  knowledgeForm.id = item?.id
  knowledgeForm.title = item?.title || ''
  knowledgeForm.category = item?.category || '售后'
  knowledgeForm.content = item?.content || ''
  knowledgeForm.keywords = item?.keywords || ''
  knowledgeForm.priority = item?.priority ?? 0
  knowledgeVisible.value = true
}
async function saveKnowledge() {
  if (!knowledgeForm.title.trim() || !knowledgeForm.content.trim()) {
    ElMessage.warning('标题和正文都要填写')
    return
  }
  knowledgeSaving.value = true
  try {
    const payload = {
      title: knowledgeForm.title.trim(), category: knowledgeForm.category,
      content: knowledgeForm.content.trim(), keywords: knowledgeForm.keywords.trim(),
      priority: Number(knowledgeForm.priority) || 0
    }
    if (knowledgeForm.id) await http.put(`/admin/knowledge/articles/${knowledgeForm.id}`, payload)
    else await http.post('/admin/knowledge/articles', payload)
    ElMessage.success(knowledgeForm.id ? '已保存，检索立即生效' : '已新增并发布')
    knowledgeVisible.value = false
    await load()
  } catch (error: any) {
    ElMessage.error(error.message || '保存失败')
  } finally {
    knowledgeSaving.value = false
  }
}
async function toggleKnowledge(item: any) {
  try {
    const next = item.status === 1 ? 0 : 1
    await http.put(`/admin/knowledge/articles/${item.id}/status`, null, { params: { value: next } })
    item.status = next
    ElMessage.success(next === 1 ? '已发布，检索立即生效' : '已下线，不再被检索')
  } catch (error: any) {
    ElMessage.error(error.message || '操作失败')
  }
}
function openReply(review: any) {
  reviewReplyTarget.value = review
  reviewReplyContent.value = ''
  reviewReplyVisible.value = true
}
async function submitReply() {
  if (!reviewReplyTarget.value) return
  if (!reviewReplyContent.value.trim()) { ElMessage.warning('写两句再回复'); return }
  try {
    await http.post(`/reviews/${reviewReplyTarget.value.id}/reply`, { content: reviewReplyContent.value.trim() })
    ElMessage.success('回复已发布')
    reviewReplyVisible.value = false
    await loadReviews()
  } catch (error: any) { ElMessage.error(error.message || '回复失败') }
}
async function toggleReview(review: any) {
  const hiding = review.status === 'VISIBLE'
  let reason = ''
  if (hiding) {
    try {
      const result = await ElMessageBox.prompt('隐藏必须填写原因，操作会写入审计日志', '隐藏评价', {
        inputPlaceholder: '例如：含外部联系方式 / 与商品无关的广告',
        inputValidator: (value: string) => (value && value.trim() ? true : '请填写原因'),
        confirmButtonText: '隐藏', cancelButtonText: '取消'
      })
      reason = result.value.trim()
    } catch { return }
  } else {
    try {
      await ElMessageBox.confirm('恢复后该评价会重新出现在商品页，并计入评分统计。', '恢复评价', { type: 'info' })
    } catch { return }
  }
  try {
    await http.put(`/admin/reviews/${review.id}/status`, { value: hiding ? 0 : 1, reason })
    ElMessage.success(hiding ? '评价已隐藏' : '评价已恢复')
    await loadReviews()
  } catch (error: any) { ElMessage.error(error.message || '操作失败') }
}

onMounted(async () => { await load(); if (isSeller.value || isAdmin.value) await loadReviews() })
</script>

<template>
  <div v-loading="loading" class="dash shell">
    <header class="dash-head">
      <div>
        <div class="dash-title">
          <h1>{{ isAdmin ? '平台管理控制台' : '商家工作台' }}</h1>
          <span class="m-tag m-tag--soft">{{ roleLabel[role] || role }}</span>
        </div>
        <p class="dash-sub">{{ isAdmin ? '管理用户身份、商品审核与售后裁决' : '管理商品、处理订单发货与售后审核' }}</p>
      </div>
      <div class="dash-actions">
        <button class="m-btn m-btn--sm" @click="load"><el-icon><Refresh /></el-icon>刷新数据</button>
        <button v-if="isSeller" class="m-btn m-btn--primary m-btn--sm" @click="openProduct()"><el-icon><Plus /></el-icon>发布商品</button>
      </div>
    </header>

    <!-- KPI -->
    <section class="kpi-grid">
      <div v-for="kpi in kpis" :key="kpi.label" class="kpi-card">
        <span class="kpi-label">{{ kpi.label }}</span>
        <b class="kpi-value">{{ kpi.value }}</b>
        <small class="kpi-note">{{ kpi.note }}</small>
      </div>
    </section>

    <!-- 经营分析：实收 / 退款 / 净收入 + 近 7 天走势 + 热销榜（商家口径带 TOP 商品） -->
    <section v-if="analytics" class="m-card report-card">
      <div class="report-head">
        <h2>经营分析</h2>
        <small>口径：实收 − 实退 = 净收入，退款只认退款流水</small>
      </div>
      <div class="report-body">
        <div class="report-stats">
          <div class="report-stat">
            <span>实收</span>
            <b>¥{{ money(analytics.paidAmount).int }}<em>.{{ money(analytics.paidAmount).dec }}</em></b>
            <small>{{ analytics.paidOrders }} 笔已支付订单</small>
          </div>
          <div class="report-stat">
            <span>退款</span>
            <b>¥{{ money(analytics.refundAmount).int }}<em>.{{ money(analytics.refundAmount).dec }}</em></b>
            <small>{{ analytics.refundCount }} 笔退款流水</small>
          </div>
          <div class="report-stat">
            <span>净收入</span>
            <b>¥{{ money(analytics.netAmount).int }}<em>.{{ money(analytics.netAmount).dec }}</em></b>
            <small>已扣除退款</small>
          </div>
        </div>
        <div class="report-trend">
          <div v-for="day in analytics.salesTrend" :key="day.day" class="trend-col" :title="`${day.day} ¥${day.amount}`">
            <div class="trend-track"><i :style="{ height: barHeight(day.amount) }"></i></div>
            <small>{{ day.day.slice(5) }}</small>
          </div>
        </div>
      </div>
      <ol v-if="analytics.topProducts?.length" class="report-top">
        <li v-for="(item, index) in analytics.topProducts" :key="item.productId">
          <span class="top-rank">{{ index + 1 }}</span>
          <span class="top-name">{{ item.productName }}</span>
          <em>{{ item.quantity }} 件</em>
          <b>¥{{ money(item.amount).int }}.{{ money(item.amount).dec }}</b>
        </li>
      </ol>
    </section>

    <!-- 数据区 -->
    <section class="m-card data-card">
      <div class="data-tabs">
        <button :class="{ active: activeTab === 'products' }" @click="activeTab = 'products'">商品管理<em>{{ pager.products.total }}</em></button>
        <button :class="{ active: activeTab === 'orders' }" @click="activeTab = 'orders'">订单管理<em>{{ pager.orders.total }}</em></button>
        <button :class="{ active: activeTab === 'afterSales' }" @click="activeTab = 'afterSales'">售后审核<em>{{ afterSales.length }}</em></button>
        <button v-if="isSeller" :class="{ active: activeTab === 'coupons' }" @click="activeTab = 'coupons'">优惠券<em>{{ coupons.length }}</em></button>
        <button v-if="isSeller || isAdmin" :class="{ active: activeTab === 'reviews' }" @click="activeTab = 'reviews'">商品评价<em>{{ reviewList.length }}</em><span v-if="pendingReplyCount > 0" class="tab-badge">{{ pendingReplyCount }} 待回复</span></button>
        <button v-if="isAdmin" :class="{ active: activeTab === 'users' }" @click="activeTab = 'users'">用户管理<em>{{ pager.users.total }}</em></button>
        <button v-if="isAdmin" :class="{ active: activeTab === 'shops' }" @click="activeTab = 'shops'">店铺审核<em>{{ shopPager.total }}</em></button>
        <button v-if="isAdmin" :class="{ active: activeTab === 'invoices' }" @click="activeTab = 'invoices'">发票管理<em>{{ invoices.length }}</em></button>
        <button v-if="isAdmin" :class="{ active: activeTab === 'knowledge' }" @click="activeTab = 'knowledge'">知识库<em>{{ knowledgeTotal }}</em></button>
        <button v-if="isAdmin" :class="{ active: activeTab === 'audit' }" @click="activeTab = 'audit'">审计日志<em>{{ auditLogs.length }}</em></button>
      </div>

      <!-- 商品 -->
      <div v-if="activeTab === 'products'" class="table-wrap">
        <table class="data-table">
          <thead>
            <tr>
              <th class="col-product">商品</th>
              <th>分类</th>
              <th class="num">价格</th>
              <th class="num">库存</th>
              <th class="num">销量</th>
              <th>状态</th>
              <th class="col-op">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="product in products" :key="product.id">
              <td class="col-product">
                <div class="prod-cell">
                  <img :src="productImage(product)" :alt="product.name" @error="handleProductImageError($event, product)" />
                  <div>
                    <p class="prod-name">{{ product.name }}</p>
                    <small>{{ product.brand || '未设置品牌' }} · ID {{ product.id }}</small>
                  </div>
                </div>
              </td>
              <td>{{ categories.find(c => c.id === product.categoryId)?.name || '—' }}</td>
              <td class="num"><span class="m-price m-price--sm"><span class="symbol">¥</span><span class="int">{{ money(product.price).int }}</span><span class="dec">.{{ money(product.price).dec }}</span></span></td>
              <td class="num">{{ product.stock }}</td>
              <td class="num">{{ product.sales || 0 }}</td>
              <td>
                <span :class="['state', product.status === 1 ? 'on' : 'off']">{{ product.status === 1 ? '在售' : '待审核 / 已下架' }}</span>
              </td>
              <td class="col-op">
                <button class="link-btn" @click="openProduct(product)">编辑</button>
                <button v-if="isSeller" class="link-btn" @click="toggleProductStatus(product)">{{ product.status === 1 ? '下架' : '上架' }}</button>
                <button v-else class="link-btn" @click="auditProduct(product)">{{ product.status === 1 ? '下架' : '审核上架' }}</button>
                <button class="link-btn" @click="router.push(`/products/${product.id}`)">查看</button>
              </td>
            </tr>
            <tr v-if="!products.length"><td colspan="7" class="empty-row">暂无商品</td></tr>
          </tbody>
        </table>
        <div v-if="pager.products.total > pager.products.size" class="table-pager">
          <el-pagination background layout="prev, pager, next" :total="pager.products.total"
                         :page-size="pager.products.size" :current-page="pager.products.page"
                         @current-change="(value: number) => changePage('products', value)" />
        </div>

      </div>

      <!-- 订单 -->
      <div v-else-if="activeTab === 'orders'" class="table-wrap">
        <table class="data-table">
          <thead>
            <tr>
              <th>订单号</th>
              <th class="num">金额</th>
              <th>状态</th>
              <th>支付</th>
              <th>退款</th>
              <th>发货单号</th>
              <th>下单时间</th>
              <th class="col-op">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="order in orders" :key="order.id">
              <td class="mono">{{ order.orderNo }}</td>
              <td class="num">¥{{ money(order.totalAmount).int }}.{{ money(order.totalAmount).dec }}</td>
              <td><span class="state">{{ statusLabel[order.status] || order.status }}</span></td>
              <td><span :class="['state', order.paymentStatus === 'PAID' ? 'on' : 'off']">{{ order.paymentStatus === 'PAID' ? '已支付' : '未支付' }}</span></td>
              <td>
                <span v-if="order.refundStatus === 'FULL'" class="state off">已全额退款</span>
                <span v-else-if="order.refundStatus === 'PARTIAL'" class="state wait">部分退款 ¥{{ money(order.refundedAmount).int }}.{{ money(order.refundedAmount).dec }}</span>
                <span v-else class="muted">—</span>
              </td>
              <td class="mono muted">{{ order.trackingNo || '—' }}</td>
              <td class="muted">{{ formatTime(order.createdAt) }}</td>
              <td class="col-op">
                <button v-if="isSeller && order.status === 'PAID'" class="link-btn strong" @click="ship(order)">发货</button>
                <span v-else class="muted">—</span>
              </td>
            </tr>
            <tr v-if="!orders.length"><td colspan="8" class="empty-row">暂无订单</td></tr>
          </tbody>
        </table>
        <div v-if="pager.orders.total > pager.orders.size" class="table-pager">
          <el-pagination background layout="prev, pager, next" :total="pager.orders.total"
                         :page-size="pager.orders.size" :current-page="pager.orders.page"
                         @current-change="(value: number) => changePage('orders', value)" />
        </div>

      </div>

      <!-- 售后 -->
      <div v-else-if="activeTab === 'afterSales'" class="table-wrap">
        <table class="data-table">
          <thead>
            <tr>
              <th>售后单</th>
              <th>订单 ID</th>
              <th>类型</th>
              <th class="num">金额</th>
              <th>退款单号</th>
              <th>状态</th>
              <th>原因</th>
              <th class="col-op">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in afterSales" :key="item.id">
              <td class="mono">#{{ item.id }}</td>
              <td class="mono">{{ item.orderId }}</td>
              <td>{{ afterSaleType[item.type] || item.type }}</td>
              <td class="num">¥{{ money(item.amount).int }}.{{ money(item.amount).dec }}</td>
              <td class="mono">{{ item.refundNo || '—' }}</td>
              <td><span :class="['state', item.status === 'APPROVED' ? 'on' : item.status === 'REJECTED' ? 'off' : 'wait']">{{ item.status === 'PENDING_REVIEW' ? '待审核' : item.status === 'APPROVED' ? '已通过' : '已拒绝' }}</span></td>
              <td class="reason">{{ item.reason || '—' }}</td>
              <td class="col-op">
                <template v-if="item.status === 'PENDING_REVIEW'">
                  <button class="link-btn strong" @click="auditAfterSale(item, true)">通过</button>
                  <button class="link-btn" @click="auditAfterSale(item, false)">拒绝</button>
                </template>
                <span v-else class="muted">已处理</span>
              </td>
            </tr>
            <tr v-if="!afterSales.length"><td colspan="8" class="empty-row">暂无售后单</td></tr>
          </tbody>
        </table>
      </div>

      <!-- 用户 -->
      <div v-else-if="activeTab === 'users'" class="table-wrap">
        <table class="data-table">
          <thead>
            <tr>
              <th>用户</th>
              <th>角色</th>
              <th>手机号</th>
              <th>状态</th>
              <th class="col-op">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="user in users" :key="user.id">
              <td>
                <div class="user-cell">
                  <span class="user-avatar">{{ (user.nickname || user.username || 'U').slice(0, 1) }}</span>
                  <div>
                    <p>{{ user.nickname || user.username }}</p>
                    <small>{{ user.username }} · ID {{ user.id }}</small>
                  </div>
                </div>
              </td>
              <td>
                <el-select :model-value="user.role" size="small" style="width: 110px" @change="(value: string) => updateRole(user, value)">
                  <el-option label="买家" value="BUYER" />
                  <el-option label="商家" value="SELLER" />
                  <el-option label="管理员" value="ADMIN" />
                </el-select>
              </td>
              <td class="muted">{{ user.phone || '—' }}</td>
              <td><span :class="['state', user.status === 1 ? 'on' : 'off']">{{ user.status === 1 ? '正常' : '已停用' }}</span></td>
              <td class="col-op">
                <button class="link-btn" @click="toggleUser(user)">{{ user.status === 1 ? '停用' : '启用' }}</button>
              </td>
            </tr>
            <tr v-if="!users.length"><td colspan="5" class="empty-row">暂无用户</td></tr>
          </tbody>
        </table>
        <div v-if="pager.users.total > pager.users.size" class="table-pager">
          <el-pagination background layout="prev, pager, next" :total="pager.users.total"
                         :page-size="pager.users.size" :current-page="pager.users.page"
                         @current-change="(value: number) => changePage('users', value)" />
        </div>

      </div>

      <!-- 店铺入驻 -->
      <div v-else-if="activeTab === 'shops'" class="table-wrap">
        <table class="data-table">
          <thead>
            <tr>
              <th>店铺</th>
              <th>申请人 ID</th>
              <th>简介</th>
              <th>状态</th>
              <th>申请时间</th>
              <th class="col-op">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in shops" :key="item.id">
              <td>
                <p class="prod-name">{{ item.name }}</p>
                <small class="muted">店铺 ID {{ item.id }}</small>
              </td>
              <td class="mono">{{ item.sellerId }}</td>
              <td class="reason">{{ item.description || '—' }}</td>
              <td>
                <span :class="['state', item.status === 'ACTIVE' ? 'on' : item.status === 'REJECTED' ? 'off' : 'wait']">
                  {{ item.status === 'ACTIVE' ? '已开通' : item.status === 'REJECTED' ? '已拒绝' : '待审核' }}
                </span>
                <small v-if="item.auditRemark" class="muted">{{ item.auditRemark }}</small>
              </td>
              <td class="muted">{{ formatTime(item.createdAt) }}</td>
              <td class="col-op">
                <template v-if="item.status === 'PENDING'">
                  <button class="link-btn strong" @click="auditShop(item, true)">通过</button>
                  <button class="link-btn" @click="auditShop(item, false)">拒绝</button>
                </template>
                <span v-else class="muted">已处理</span>
              </td>
            </tr>
            <tr v-if="!shops.length"><td colspan="6" class="empty-row">暂无开店申请</td></tr>
          </tbody>
        </table>
        <div v-if="shopPager.total > shopPager.size" class="table-pager">
          <el-pagination background layout="prev, pager, next" :total="shopPager.total"
                         :page-size="shopPager.size" :current-page="shopPager.page"
                         @current-change="(value: number) => { shopPager.page = value; loadShops() }" />
        </div>
      </div>

      <!-- 发票 -->
      <div v-else-if="activeTab === 'invoices'" class="table-wrap">
        <table class="data-table">
          <thead>
            <tr>
              <th>发票抬头</th>
              <th>订单号</th>
              <th class="num">金额</th>
              <th>类型</th>
              <th>状态</th>
              <th>发票号</th>
              <th class="col-op">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="invoice in invoices" :key="invoice.id">
              <td>
                <p class="prod-name">{{ invoice.title }}</p>
                <small class="muted">{{ invoice.taxNo || '个人发票' }}</small>
              </td>
              <td class="mono">{{ invoice.orderNo }}</td>
              <td class="num">¥{{ moneyOf(invoice.amount).int }}.{{ moneyOf(invoice.amount).dec }}</td>
              <td>{{ invoice.type === 2 ? '企业' : '个人' }}</td>
              <td>
                <span :class="['state', invoice.status === 'ISSUED' ? 'on' : invoice.status === 'APPLIED' ? 'wait' : 'off']">
                  {{ invoice.status === 'APPLIED' ? '待开具' : invoice.status === 'ISSUED' ? '已开具' : invoice.status === 'REJECTED' ? '已驳回' : '已红冲' }}
                </span>
              </td>
              <td class="mono">{{ invoice.invoiceNo || '—' }}</td>
              <td class="col-op">
                <template v-if="invoice.status === 'APPLIED'">
                  <button class="link-btn strong" @click="issueInvoice(invoice)">开具</button>
                  <button class="link-btn" @click="rejectInvoice(invoice)">驳回</button>
                </template>
                <button v-else-if="invoice.status === 'ISSUED'" class="link-btn" @click="voidInvoice(invoice)">红冲</button>
                <span v-else class="muted">—</span>
              </td>
            </tr>
            <tr v-if="!invoices.length"><td colspan="7" class="empty-row">暂无发票申请</td></tr>
          </tbody>
        </table>
      </div>

      <!-- 知识库 -->
      <div v-else-if="activeTab === 'knowledge'" class="table-wrap">
        <div class="audit-bar">
          <span class="muted">共 {{ knowledgeTotal }} 条 · 下线后不再参与 AI 检索，历史引用不断链</span>
          <button class="m-btn m-btn--sm m-btn--primary" @click="openKnowledge()"><el-icon><Plus /></el-icon>新增条目</button>
        </div>
        <table class="data-table">
          <thead>
            <tr>
              <th>标题</th>
              <th>分类</th>
              <th>关键词</th>
              <th>优先级</th>
              <th>状态</th>
              <th class="col-op">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in knowledgeList" :key="item.id">
              <td class="prod-name">{{ item.title }}</td>
              <td>{{ item.category }}</td>
              <td class="muted">{{ item.keywords || '—' }}</td>
              <td>{{ item.priority }}</td>
              <td><span :class="['state', item.status === 1 ? 'on' : 'off']">{{ item.status === 1 ? '已发布' : '已下线' }}</span></td>
              <td class="col-op">
                <button class="link-btn" @click="openKnowledge(item)">编辑</button>
                <button class="link-btn" :class="{ danger: item.status === 1 }" @click="toggleKnowledge(item)">
                  {{ item.status === 1 ? '下线' : '发布' }}
                </button>
              </td>
            </tr>
            <tr v-if="!knowledgeList.length"><td colspan="6" class="empty-row">暂无知识条目</td></tr>
          </tbody>
        </table>
      </div>

      <!-- 商品评价 -->
      <div v-else-if="activeTab === 'reviews'" class="table-wrap">
        <div class="audit-bar">
          <span class="muted">共 {{ reviewList.length }} 条 · 商品评分只统计可见评价，隐藏与恢复都会写审计</span>
        </div>
        <table class="data-table">
          <thead>
            <tr>
              <th>商品</th>
              <th>评分</th>
              <th>评价内容</th>
              <th>状态</th>
              <th class="col-op">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="review in reviewList" :key="review.id">
              <td class="prod-name">商品 #{{ review.productId }}</td>
              <td><span class="rev-star">{{ '★'.repeat(review.rating) }}</span><span class="muted">{{ '☆'.repeat(5 - review.rating) }}</span></td>
              <td class="rev-content">
                <div>{{ review.content }}</div>
                <div v-if="review.appendContent" class="rev-sub">追评：{{ review.appendContent }}</div>
                <div v-if="review.replyContent" class="rev-sub rev-reply">已回复：{{ review.replyContent }}</div>
              </td>
              <td>
                <span :class="['state', review.status === 'VISIBLE' ? 'on' : 'off']">{{ review.status === 'VISIBLE' ? '可见' : '已隐藏' }}</span>
                <div v-if="review.hideReason" class="rev-sub">{{ review.hideReason }}</div>
              </td>
              <td class="col-op">
                <button v-if="isSeller && !review.replyContent && review.status === 'VISIBLE'" class="link-btn" @click="openReply(review)">回复</button>
                <button v-if="isAdmin" class="link-btn" :class="{ danger: review.status === 'VISIBLE' }" @click="toggleReview(review)">
                  {{ review.status === 'VISIBLE' ? '隐藏' : '恢复' }}
                </button>
              </td>
            </tr>
            <tr v-if="!reviewList.length"><td colspan="5" class="muted">暂无评价</td></tr>
          </tbody>
        </table>
      </div>

      <div v-else-if="activeTab === 'coupons'" class="table-wrap">
        <div class="audit-bar">
          <span class="muted">共 {{ coupons.length }} 张券 · 券门槛按优惠前商品金额计算，退款不返券</span>
          <button class="m-btn m-btn--sm" @click="openCoupon"><el-icon><Plus /></el-icon>新建优惠券</button>
        </div>
        <table class="data-table">
          <thead>
            <tr>
              <th>券名称</th>
              <th class="num">门槛 / 优惠</th>
              <th class="num">已领 / 总量</th>
              <th>限领</th>
              <th>有效期</th>
              <th>状态</th>
              <th class="col-op">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="coupon in coupons" :key="coupon.id">
              <td class="prod-name">{{ coupon.name }}</td>
              <td class="num">¥{{ money(coupon.thresholdAmount).int }} / <b class="cut">-¥{{ money(coupon.discountAmount).int }}</b></td>
              <td class="num">{{ coupon.claimedQuantity }} / {{ coupon.totalQuantity }}</td>
              <td>{{ coupon.perUserLimit }} 张</td>
              <td class="mono muted">{{ formatTime(coupon.startAt) }} ~ {{ formatTime(coupon.endAt) }}</td>
              <td><span :class="['state', coupon.onSale ? 'on' : 'off']">{{ coupon.onSale ? '发放中' : '已停用' }}</span></td>
              <td class="col-op">
                <button class="link-btn" @click="toggleCoupon(coupon)">{{ coupon.onSale ? '停用' : '启用' }}</button>
                <button class="link-btn danger" @click="deleteCoupon(coupon)">删除</button>
              </td>
            </tr>
            <tr v-if="!coupons.length"><td colspan="7" class="empty-row">还没有优惠券，点击右上角新建</td></tr>
          </tbody>
        </table>
      </div>

      <!-- 审计 -->
      <div v-else class="table-wrap">
        <div class="audit-bar">
          <span v-if="auditReport" :class="['state', auditReport.valid ? 'on' : 'off']">
            {{ auditReport.valid ? '链完整' : '链异常：' + auditReport.message }}
          </span>
          <span v-else class="muted">共 {{ auditLogs.length }} 条操作记录</span>
          <button class="m-btn m-btn--sm" @click="verifyChain">校验完整性</button>
        </div>
        <table class="data-table">
          <thead>
            <tr>
              <th>时间</th>
              <th>操作人</th>
              <th>动作</th>
              <th>目标</th>
              <th>摘要</th>
              <th>IP</th>
              <th>哈希</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="log in auditLogs" :key="log.id">
              <td class="mono">{{ auditTime(log.createdAt) }}</td>
              <td>{{ log.actorRole }} #{{ log.actorId }}</td>
              <td><span class="state">{{ log.action }}</span></td>
              <td class="mono">{{ log.targetType || '—' }} {{ log.targetId || '' }}</td>
              <td class="reason" :title="log.detail">{{ log.detail || '—' }}</td>
              <td class="mono muted">{{ log.ip || '—' }}</td>
              <td class="mono muted">{{ (log.hash || '').slice(0, 10) }}</td>
            </tr>
            <tr v-if="!auditLogs.length"><td colspan="7" class="empty-row">暂无审计记录</td></tr>
          </tbody>
        </table>
      </div>
    </section>

    <!-- 商品编辑 -->
    <el-dialog v-model="productDialogVisible" :title="editingProductId ? '编辑商品' : '发布商品'" width="600px" :close-on-click-modal="false">
      <el-form ref="productFormRef" :model="productForm" :rules="productRules" label-position="top">
        <el-form-item label="商品名称" prop="name">
          <el-input v-model="productForm.name" maxlength="128" show-word-limit placeholder="例如：Quiet Air Pro 降噪耳机" />
        </el-form-item>
        <div class="dialog-grid">
          <el-form-item label="分类" prop="categoryId">
            <el-select v-model="productForm.categoryId" style="width: 100%">
              <el-option v-for="category in categories" :key="category.id" :label="category.name" :value="category.id" />
            </el-select>
          </el-form-item>
          <el-form-item label="品牌" prop="brand">
            <el-input v-model="productForm.brand" maxlength="64" />
          </el-form-item>
        </div>
        <div class="dialog-grid">
          <el-form-item label="价格" prop="price">
            <el-input-number v-model="productForm.price" :min="0.01" :precision="2" :step="10" style="width: 100%" />
          </el-form-item>
          <el-form-item label="库存" prop="stock">
            <el-input-number v-model="productForm.stock" :min="0" style="width: 100%" />
          </el-form-item>
        </div>
        <el-form-item label="主图地址" prop="mainImage">
          <el-input v-model="productForm.mainImage" maxlength="512" placeholder="可填写图片 URL，留空时使用分类默认图" />
        </el-form-item>
        <el-form-item label="商品描述" prop="description">
          <el-input v-model="productForm.description" type="textarea" :rows="4" maxlength="2000" show-word-limit />
        </el-form-item>
      </el-form>
      <template #footer>
        <button class="m-btn" @click="productDialogVisible = false">取消</button>
        <button class="m-btn m-btn--primary" :disabled="productSaving" @click="saveProduct">{{ productSaving ? '保存中…' : '保存' }}</button>
      </template>
    </el-dialog>

    <el-dialog v-model="couponDialogVisible" title="新建优惠券" width="480px">
      <div class="coupon-form">
        <label class="field"><span>券名称</span><el-input v-model="couponForm.name" maxlength="64" placeholder="如：满 300 减 50" /></label>
        <div class="field-row">
          <label class="field"><span>使用门槛（元）</span><el-input-number v-model="couponForm.thresholdAmount" :min="1" :step="10" controls-position="right" /></label>
          <label class="field"><span>优惠金额（元）</span><el-input-number v-model="couponForm.discountAmount" :min="1" :step="5" controls-position="right" /></label>
        </div>
        <div class="field-row">
          <label class="field"><span>发行总量</span><el-input-number v-model="couponForm.totalQuantity" :min="1" :step="10" controls-position="right" /></label>
          <label class="field"><span>每人限领</span><el-input-number v-model="couponForm.perUserLimit" :min="1" :max="10" controls-position="right" /></label>
        </div>
        <div class="field-row">
          <label class="field"><span>开始时间</span><el-date-picker v-model="couponForm.startAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" placeholder="开始时间" /></label>
          <label class="field"><span>结束时间</span><el-date-picker v-model="couponForm.endAt" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" placeholder="结束时间" /></label>
        </div>
        <p class="coupon-tip">券一经发布即可被领取；停用后已领的券仍可使用至有效期结束。</p>
      </div>
      <template #footer>
        <button class="m-btn" @click="couponDialogVisible = false">取消</button>
        <button class="m-btn m-btn--primary" :disabled="couponSaving" @click="saveCoupon">{{ couponSaving ? '发布中…' : '发布' }}</button>
      </template>
    </el-dialog>
    <el-dialog v-model="reviewReplyVisible" title="回复评价" width="440px">
      <p class="muted" style="margin:0 0 10px">{{ reviewReplyTarget?.content }}</p>
      <el-input v-model="reviewReplyContent" type="textarea" :rows="3" maxlength="500" show-word-limit
                placeholder="回复会展示在商品页，不能修改买家原文" />
      <p class="muted" style="margin:10px 0 0;font-size:12px">每条评价只能回复一次。</p>
      <template #footer>
        <button class="m-btn" @click="reviewReplyVisible = false">取消</button>
        <button class="m-btn m-btn--primary" @click="submitReply">发布回复</button>
      </template>
    </el-dialog>

    <el-dialog v-model="knowledgeVisible" :title="knowledgeForm.id ? '编辑知识条目' : '新增知识条目'" width="620px" :close-on-click-modal="false">
      <div class="dialog-grid">
        <label>标题
          <el-input v-model="knowledgeForm.title" maxlength="120" placeholder="例如：退货退款申请条件" />
        </label>
        <label>分类
          <el-select v-model="knowledgeForm.category" style="width: 100%">
            <el-option v-for="name in ['配送', '退换', '发票', '优惠券', '售后', '账号', 'AI 服务', '其他']"
                       :key="name" :label="name" :value="name" />
          </el-select>
        </label>
        <label class="full">正文
          <el-input v-model="knowledgeForm.content" type="textarea" :rows="6" maxlength="2000" show-word-limit
                    placeholder="只写平台当前真实执行的规则，AI 会原样引用" />
        </label>
        <label class="full">关键词（空格分隔）
          <el-input v-model="knowledgeForm.keywords" maxlength="255" placeholder="退货 退款 无理由 —— 用于补同义词召回" />
        </label>
        <label>优先级
          <el-input-number v-model="knowledgeForm.priority" :min="0" :max="100" style="width: 100%" />
        </label>
      </div>
      <p class="muted" style="margin:10px 0 0;font-size:12px">保存后立即参与检索；已有回答里的旧引用不受影响。</p>
      <template #footer>
        <button class="m-btn" @click="knowledgeVisible = false">取消</button>
        <button class="m-btn m-btn--primary" :disabled="knowledgeSaving" @click="saveKnowledge">
          {{ knowledgeSaving ? '保存中…' : '保存' }}
        </button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.dash { padding: 22px 0 60px; }
.dash-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 20px; margin-bottom: 18px; }
.dash-title { display: flex; align-items: center; gap: 10px; }
.dash-title h1 { font-size: 24px; font-weight: 700; }
.dash-sub { margin-top: 6px; color: var(--ink-3); font-size: 13px; }
.dash-actions { display: flex; gap: 8px; }

.kpi-grid { display: grid; grid-template-columns: repeat(4, 1fr); gap: 14px; margin-bottom: 16px; }
.kpi-card { padding: 18px; border: 1px solid var(--line); border-radius: var(--radius-l); background: var(--surface); }
.kpi-label { color: var(--ink-3); font-size: 12px; }
.kpi-value { display: block; margin: 6px 0 2px; font-size: 26px; font-weight: 700; letter-spacing: -.02em; font-variant-numeric: tabular-nums; }
.kpi-note { color: var(--ink-4); font-size: 11px; }

/* 经营分析 */
.report-card { margin-bottom: 16px; padding: 18px 20px; }
.report-head { display: flex; align-items: baseline; gap: 10px; margin-bottom: 14px; }
.report-head h2 { font-size: 15px; font-weight: 600; }
.report-head small { color: var(--ink-4); font-size: 11px; }
.report-body { display: grid; grid-template-columns: minmax(0, 1fr) minmax(240px, 320px); gap: 24px; align-items: end; }
.report-stats { display: grid; grid-template-columns: repeat(3, 1fr); gap: 14px; }
.report-stat span { display: block; color: var(--ink-3); font-size: 12px; }
.report-stat b { display: block; margin: 4px 0 2px; font-size: 22px; font-weight: 700; font-variant-numeric: tabular-nums; }
.report-stat b em { font-size: 13px; font-style: normal; color: var(--ink-3); }
.report-stat small { color: var(--ink-4); font-size: 11px; }
.report-trend { display: flex; align-items: flex-end; gap: 6px; height: 92px; }
.trend-col { flex: 1; display: flex; flex-direction: column; align-items: center; gap: 6px; height: 100%; }
.trend-track { position: relative; flex: 1; width: 100%; border-radius: 4px; background: var(--surface-2); }
.trend-track i { position: absolute; bottom: 0; left: 0; width: 100%; border-radius: 4px; background: var(--brand); opacity: .82; }
.trend-col small { color: var(--ink-4); font-size: 10px; }
.report-top { display: grid; gap: 6px; margin-top: 14px; padding-top: 12px; border-top: 1px dashed var(--line); }
.report-top li { display: grid; grid-template-columns: 22px minmax(0, 1fr) 70px 90px; align-items: center; gap: 8px; font-size: 12px; color: var(--ink-2); }
.report-top .top-rank { width: 20px; height: 20px; border-radius: 6px; background: var(--surface-2); color: var(--ink-3); font-size: 11px; text-align: center; line-height: 20px; }
.report-top .top-name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.report-top em { color: var(--ink-3); font-style: normal; text-align: right; }
.report-top b { text-align: right; font-variant-numeric: tabular-nums; }

@media (max-width: 900px) {
  .report-body { grid-template-columns: minmax(0, 1fr); }
  .report-stats { grid-template-columns: repeat(3, minmax(0, 1fr)); }
}


.data-card { overflow: hidden; }
.data-tabs { display: flex; gap: 2px; padding: 0 6px; border-bottom: 1px solid var(--line); background: var(--surface-2); }
.data-tabs button {
  display: inline-flex; align-items: center; gap: 6px; height: 46px; padding: 0 18px;
  border: 0; border-bottom: 2px solid transparent; background: none; color: var(--ink-2); font-size: 14px; cursor: pointer;
}
.data-tabs button:hover { color: var(--brand); }
.data-tabs button.active { border-bottom-color: var(--brand); background: var(--surface); color: var(--brand); font-weight: 600; }
.data-tabs em { padding: 1px 6px; border-radius: 8px; background: var(--surface); color: var(--ink-3); font-size: 11px; font-style: normal; }
.data-tabs button.active em { background: var(--brand-soft); color: var(--brand); }
.data-tabs .tab-badge { padding: 1px 6px; border-radius: 8px; background: var(--warn-soft); color: var(--warn); font-size: 11px; }

.table-wrap { overflow-x: auto; }
.table-pager { display: flex; justify-content: flex-end; padding: 14px 16px; border-top: 1px solid var(--line); }
.coupon-form { display: flex; flex-direction: column; gap: 12px; }
.field-row { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.field { display: flex; flex-direction: column; gap: 6px; }
.field > span { color: var(--ink-3); font-size: 12px; }
.coupon-tip { color: var(--ink-4); font-size: 11px; line-height: 1.6; }
.cut { color: var(--brand); }
.audit-bar { display: flex; align-items: center; gap: 12px; padding: 12px 16px; border-bottom: 1px solid var(--line); background: var(--surface-2); font-size: 12px; }
.audit-bar .m-btn { margin-left: auto; }
.data-table { width: 100%; border-collapse: collapse; font-size: 13px; }
.data-table th {
  padding: 11px 16px; border-bottom: 1px solid var(--line); background: var(--surface);
  color: var(--ink-3); font-size: 12px; font-weight: 500; text-align: left; white-space: nowrap;
}
.data-table td { padding: 12px 16px; border-bottom: 1px solid var(--line); color: var(--ink-2); vertical-align: middle; }
.data-table tbody tr:hover { background: var(--surface-2); }
.data-table .num { text-align: right; font-variant-numeric: tabular-nums; }
.data-table th.num { text-align: right; }
.col-product { min-width: 260px; }
.col-op { padding-right: 22px; text-align: right; white-space: nowrap; }
.col-op .link-btn + .link-btn { margin-left: 14px; }
.link-btn { border: 0; background: none; color: var(--ink-3); font-size: 12px; cursor: pointer; padding: 0; }
.link-btn:hover { color: var(--brand); }
.link-btn.danger:hover { color: #d92b2b; }
.link-btn.strong { color: var(--brand); font-weight: 600; }
.mono { font-variant-numeric: tabular-nums; font-size: 12px; }
.muted { color: var(--ink-4); font-size: 12px; }
.reason { max-width: 220px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.empty-row { padding: 40px 0 !important; color: var(--ink-4); text-align: center; }

.prod-cell { display: flex; align-items: center; gap: 10px; }
.prod-cell img { width: 44px; height: 44px; flex: none; object-fit: cover; border: 1px solid var(--line); border-radius: var(--radius-s); }
.prod-name { font-weight: 500; color: var(--ink); line-height: 1.4; max-width: 260px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.prod-cell small { color: var(--ink-4); font-size: 11px; }

.user-cell { display: flex; align-items: center; gap: 10px; }
.user-avatar { display: grid; place-items: center; width: 34px; height: 34px; border-radius: 50%; background: var(--surface-2); color: var(--ink-2); font-size: 13px; font-weight: 600; }
.user-cell p { color: var(--ink); font-weight: 500; }
.user-cell small { color: var(--ink-4); font-size: 11px; }

.state { display: inline-block; padding: 2px 8px; border-radius: var(--radius-xs); background: var(--surface-2); color: var(--ink-3); font-size: 11px; }
.state.on { background: var(--ok-soft); color: var(--ok); }
.state.off { background: #f4f5f7; color: var(--ink-4); }
.state.wait { background: var(--warn-soft); color: var(--warn); }

.dialog-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 16px; }

@media (max-width: 1080px) {
  .kpi-grid { grid-template-columns: repeat(2, 1fr); }
}
@media (max-width: 700px) {
  .dash-head { flex-direction: column; }
  .kpi-grid { grid-template-columns: 1fr 1fr; gap: 10px; }
  .kpi-value { font-size: 21px; }
  .data-tabs { overflow-x: auto; }
  .dialog-grid { grid-template-columns: 1fr; }
}
.rev-star { color: #f2a33c; letter-spacing: 1px; }
.rev-content { max-width: 340px; }
.rev-sub { margin-top: 4px; font-size: 12px; color: var(--ink-4); }
.rev-reply { color: var(--brand-dark); }
</style>
