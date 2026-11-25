<script setup lang="ts">
import { onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Box, Clock, Document, Star } from '@element-plus/icons-vue'
import http from '../api/http'
import { handleProductImageError, resolveProductImage } from '../utils/productImages'

type Order = { id: number; orderNo: string; totalAmount: number; status: string; paymentStatus: string; refundStatus?: string; refundedAmount?: number; createdAt: string; remark?: string; items?: OrderItem[] }
type OrderItem = { productId?: number; productName: string; productImage?: string; quantity: number; price: number }
type OrderView = { order: Order; items: OrderItem[] }

const orders = ref<Order[]>([])
const loading = ref(false)
const currentTab = ref('ALL')
/** 服务端分页：页签切换与翻页都重新请求，不再把全部订单拉到前端过滤 */
const pager = reactive({ page: 1, size: 6, total: 0 })
const counts = ref<Record<string, number>>({})
const detailVisible = ref(false)
const detail = ref<OrderView>()
const logistics = ref<any>(null)
const invoices = ref<any[]>([])
const invoiceVisible = ref(false)
const invoiceOrder = ref<Order>()
const invoiceForm = reactive({ type: 1, title: '', taxNo: '', email: '' })
const tabs = [
  { key: 'ALL', label: '全部订单' },
  { key: 'PENDING_PAYMENT', label: '待付款' },
  { key: 'PAID', label: '待发货' },
  { key: 'SHIPPED', label: '待收货' },
  { key: 'COMPLETED', label: '已完成' }
]
const statusMap: Record<string, { label: string; tone: string }> = {
  PENDING_PAYMENT: { label: '待付款', tone: 'warn' },
  PAID: { label: '待发货', tone: 'info' },
  SHIPPED: { label: '待收货', tone: 'ai' },
  COMPLETED: { label: '已完成', tone: 'ok' },
  CANCELLED: { label: '已取消', tone: 'muted' }
}
function statusOf(status: string) { return statusMap[status] || { label: status, tone: 'muted' } }
function countOf(key: string) { return counts.value[key] || 0 }
function money(value: number) {
  const [int, dec = '00'] = Number(value || 0).toFixed(2).split('.')
  return { int: int.replace(/\B(?=(\d{3})+(?!\d))/g, ','), dec }
}
function formatTime(value?: string) { return value ? String(value).replace('T', ' ').slice(0, 16) : '—' }
function itemImage(item: OrderItem) { return resolveProductImage({ productId: item.productId, name: item.productName, mainImage: item.productImage }) }
function totalQty(items?: OrderItem[]) { return (items || []).reduce((sum, item) => sum + item.quantity, 0) }

async function loadOrders() {
  loading.value = true
  try {
    const status = currentTab.value === 'ALL' ? undefined : currentTab.value
    const response = await http.get('/orders', { params: { page: pager.page, size: pager.size, status } })
    const data = response.data?.data || {}
    orders.value = data.records || []
    pager.total = Number(data.total || 0)
    await hydrateItems(orders.value)
    try { const invoiceResponse = await http.get('/invoices/mine'); invoices.value = invoiceResponse.data?.data || [] } catch { invoices.value = [] }
  } catch (error: any) { ElMessage.error(error.message || '订单加载失败') } finally { loading.value = false }
}
/** 页签角标：单独一条聚合接口，不依赖当前页数据 */
async function loadCounts() {
  try {
    const response = await http.get('/orders/summary')
    counts.value = response.data?.data || {}
  } catch { counts.value = {} }
}
function changePage(page: number) { pager.page = page; loadOrders() }
/** 订单状态变化后列表与角标一起刷新 */
function refresh() { loadOrders(); loadCounts() }
watch(currentTab, () => { pager.page = 1; refresh() })
/** 列表接口只返回订单主体，这里并发补齐前 8 单的商品明细用于卡片展示，失败不影响列表 */
async function hydrateItems(list: Order[]) {
  await Promise.all(list.slice(0, 8).map(async (order) => {
    try {
      const response = await http.get(`/orders/${order.id}`)
      order.items = response.data?.data?.items || []
    } catch { order.items = [] }
  }))
}
async function showDetail(id: number) {
  try {
    const [detailResponse, logisticsResponse] = await Promise.all([
      http.get(`/orders/${id}`),
      // 物流在订单没有发货时返回 null，取不到不影响详情展示
      http.get(`/orders/${id}/logistics`).catch(() => null)
    ])
    detail.value = detailResponse.data?.data
    logistics.value = logisticsResponse?.data?.data || null
    detailVisible.value = true
  } catch (error: any) { ElMessage.error(error.message || '订单详情加载失败') }
}
async function pay(order: Order) {
  try { await http.post(`/payments/${order.orderNo}/mock`); ElMessage.success('支付成功'); refresh() }
  catch (error: any) { ElMessage.error(error.message || '支付失败') }
}
async function cancel(order: Order) {
  try { await http.post(`/orders/${order.id}/cancel`); ElMessage.success('订单已取消'); refresh() }
  catch (error: any) { ElMessage.error(error.message || '取消失败') }
}
async function confirm(order: Order) {
  try { await http.post(`/orders/${order.id}/confirm`); ElMessage.success('已确认收货，可在「已完成」中评价'); if (currentTab.value === 'SHIPPED') currentTab.value = 'COMPLETED'; else refresh(); loadPendingReviews() }
  catch (error: any) { ElMessage.error(error.message || '操作失败') }
}
async function applyAfterSale(order: Order) {
  try {
    const { value } = await ElMessageBox.prompt('请简要说明退款/退货原因', '申请售后', {
      inputPattern: /\S+/, inputErrorMessage: '请输入售后原因',
      confirmButtonText: '提交申请', cancelButtonText: '取消'
    })
    await http.post('/after-sales', { orderId: order.id, type: 'REFUND', reason: value })
    ElMessage.success('售后申请已提交')
  } catch (error: any) {
    if (error !== 'cancel' && error !== 'close') ElMessage.error(error.message || '售后申请失败')
  }
}
function invoiceOf(order: Order) { return invoices.value.find((item: any) => item.orderNo === order.orderNo) }
const invoiceStatusLabel: Record<string, string> = { APPLIED: '待开票', ISSUED: '已开票', REJECTED: '开票被驳回', VOIDED: '已红冲' }
function openInvoice(order: Order) {
  invoiceOrder.value = order
  Object.assign(invoiceForm, { type: 1, title: '', taxNo: '', email: '' })
  invoiceVisible.value = true
}
async function submitInvoice() {
  if (!invoiceOrder.value) return
  if (!invoiceForm.title.trim()) { ElMessage.warning('请填写发票抬头'); return }
  if (invoiceForm.type === 2 && !/^[0-9A-Za-z]{15,20}$/.test(invoiceForm.taxNo.trim())) { ElMessage.warning('企业发票需填写 15-20 位纳税人识别号'); return }
  try {
    await http.post('/invoices', {
      orderNo: invoiceOrder.value.orderNo,
      type: invoiceForm.type,
      title: invoiceForm.title.trim(),
      taxNo: invoiceForm.type === 2 ? invoiceForm.taxNo.trim() : null,
      email: invoiceForm.email.trim() || null
    })
    ElMessage.success('开票申请已提交，等待平台开具')
    invoiceVisible.value = false
    refresh()
  } catch (error: any) { ElMessage.error(error.message || '申请失败') }
}
/* ---------------- 待评价与评价提交 ---------------- */
type PendingReview = { orderItemId: number; orderId: number; orderNo: string; productId: number; productName: string; productImage?: string; amount: number; completedAt: string }
const pendingReviews = ref<PendingReview[]>([])
const reviewedOrderIds = ref<number[]>([])
const reviewVisible = ref(false)
const reviewTarget = ref<PendingReview>()
const reviewSubmitting = ref(false)
const reviewForm = reactive({ rating: 5, content: '', anonymous: false })

async function loadPendingReviews() {
  if (!localStorage.getItem('mall_token')) return
  try {
    const response = await http.get('/reviews/mine')
    const data = response.data?.data
    const posted: any[] = data?.posted || []
    pendingReviews.value = data?.pending || []
    reviewedOrderIds.value = Array.from(new Set(posted.map((item: any) => Number(item.orderId))))
  } catch {
    pendingReviews.value = []
    reviewedOrderIds.value = []
  }
}
/** 该订单下还需评价的明细，模板据此决定是否显示「去评价」。 */
function pendingOf(orderId: number) {
  return pendingReviews.value.filter(item => item.orderId === orderId)
}
/** 已有评价的订单：明细全评完后按钮换成「已评价」标签，避免用户重复找入口。 */
function reviewedOf(orderId: number) {
  return reviewedOrderIds.value.includes(orderId)
}
function openReview(item: PendingReview) {
  reviewTarget.value = item
  reviewForm.rating = 5
  reviewForm.content = ''
  reviewForm.anonymous = false
  reviewVisible.value = true
}
async function submitReview() {
  if (!reviewTarget.value) return
  if (!reviewForm.content.trim()) { ElMessage.warning('写两句使用感受再提交'); return }
  reviewSubmitting.value = true
  try {
    await http.post('/reviews', {
      orderItemId: reviewTarget.value.orderItemId,
      rating: reviewForm.rating,
      content: reviewForm.content.trim(),
      anonymous: reviewForm.anonymous
    })
    ElMessage.success('评价已发布')
    reviewVisible.value = false
    await loadPendingReviews()
  } catch (error: any) {
    ElMessage.error(error.response?.data?.message || error.message || '评价提交失败')
  } finally {
    reviewSubmitting.value = false
  }
}

onMounted(() => { refresh(); loadPendingReviews() })
</script>

<template>
  <div class="orders-page shell">
    <div class="page-head">
      <h1>我的订单</h1>
      <router-link class="back-link" to="/">继续购物</router-link>
    </div>

    <div v-if="pendingReviews.length" class="rv-banner">
      <div class="rv-banner-text">
        <b>{{ pendingReviews.length }} 件商品待评价</b>
        <span>{{ pendingReviews[0].productName }}{{ pendingReviews.length > 1 ? ' 等' : '' }}，确认收货后 30 天内可评价</span>
      </div>
      <button class="m-btn m-btn--primary" @click="openReview(pendingReviews[0])">去评价</button>
    </div>

    <div class="tabs">
      <button v-for="tab in tabs" :key="tab.key" :class="['tab', { active: currentTab === tab.key }]" @click="currentTab = tab.key">
        {{ tab.label }}<em v-if="countOf(tab.key)">{{ countOf(tab.key) }}</em>
      </button>
    </div>

    <div v-if="loading" class="m-card skeleton-wrap">
      <div v-for="i in 2" :key="i" class="skeleton" style="height: 132px; margin-bottom: 14px"></div>
    </div>

    <div v-else-if="!orders.length" class="m-card">
      <div class="m-empty">
        <span class="icon"><el-icon><Box /></el-icon></span>
        <p>这里还没有订单</p>
        <button class="m-btn m-btn--primary m-btn--sm" @click="$router.push('/')">去逛逛</button>
      </div>
    </div>

    <div v-else class="order-list">
      <article v-for="order in orders" :key="order.id" class="order-card">
        <header class="order-head">
          <div class="order-meta">
            <span class="order-no">订单号 {{ order.orderNo }}</span>
            <span class="order-time"><el-icon><Clock /></el-icon>{{ formatTime(order.createdAt) }}</span>
          </div>
          <div class="order-tags">
            <span v-if="order.refundStatus === 'FULL'" class="m-tag m-tag--ok">已退款</span>
            <span v-else-if="order.refundStatus === 'PARTIAL'" class="m-tag">部分退款</span>
            <span :class="['status-pill', statusOf(order.status).tone]">{{ statusOf(order.status).label }}</span>
          </div>
        </header>

        <div class="order-body">
          <div class="order-main">
            <div v-if="order.items?.length" class="order-goods">
              <div v-for="item in order.items.slice(0, 4)" :key="item.productName" class="goods-thumb">
                <img :src="itemImage(item)" :alt="item.productName" @error="handleProductImageError($event, { productId: item.productId, name: item.productName })" />
                <em v-if="item.quantity > 1">×{{ item.quantity }}</em>
              </div>
              <div class="goods-desc">
                <p>{{ order.items[0].productName }}<span v-if="order.items.length > 1"> 等 {{ order.items.length }} 件商品</span></p>
                <small>共 {{ totalQty(order.items) }} 件</small>
              </div>
            </div>
            <div class="order-note" v-if="order.remark">备注：{{ order.remark }}</div>
            <div class="order-amount">
              <span>实付金额</span>
              <span class="m-price m-price--md"><span class="symbol">¥</span><span class="int">{{ money(order.totalAmount).int }}</span><span class="dec">.{{ money(order.totalAmount).dec }}</span></span>
              <span class="pay-state">{{ order.paymentStatus === 'PAID' ? '已支付' : '未支付' }}</span>
            </div>
          </div>

          <div class="order-actions">
            <button class="m-btn m-btn--sm" @click="showDetail(order.id)"><el-icon><Document /></el-icon>订单详情</button>
            <button v-if="order.status === 'PENDING_PAYMENT'" class="m-btn m-btn--sm m-btn--primary" @click="pay(order)">立即支付</button>
            <button v-if="order.status === 'PENDING_PAYMENT'" class="m-btn m-btn--sm" @click="cancel(order)">取消订单</button>
            <button v-if="order.status === 'SHIPPED'" class="m-btn m-btn--sm m-btn--primary" @click="confirm(order)">确认收货</button>
            <button v-if="['PAID', 'SHIPPED', 'COMPLETED'].includes(order.status)" class="m-btn m-btn--sm" @click="applyAfterSale(order)">申请售后</button>
            <template v-if="order.status === 'COMPLETED'">
              <button v-if="pendingOf(order.id).length" class="m-btn m-btn--sm m-btn--primary" @click="openReview(pendingOf(order.id)[0])">
                <el-icon><Star /></el-icon>去评价{{ pendingOf(order.id).length > 1 ? `（${pendingOf(order.id).length}）` : '' }}
              </button>
              <span v-else-if="reviewedOf(order.id)" class="m-tag m-tag--ok">已评价</span>
              <button v-if="!invoiceOf(order)" class="m-btn m-btn--sm" @click="openInvoice(order)">申请开票</button>
              <span v-else class="m-tag m-tag--ok">{{ invoiceStatusLabel[invoiceOf(order).status] || '已申请' }}</span>
            </template>
          </div>
        </div>
      </article>
    </div>

    <div v-if="!loading && orders.length && pager.total > pager.size" class="order-pager">
      <el-pagination background layout="prev, pager, next" :total="pager.total" :page-size="pager.size"
                     :current-page="pager.page" @current-change="changePage" />
    </div>

    <!-- 详情 -->
    <el-dialog v-model="detailVisible" title="订单详情" width="560px">
      <div v-if="detail" class="detail">
        <div class="detail-head">
          <span class="order-no">{{ detail.order.orderNo }}</span>
          <div class="order-tags">
            <span v-if="detail.order.refundStatus === 'FULL'" class="m-tag m-tag--ok">已退款</span>
            <span v-else-if="detail.order.refundStatus === 'PARTIAL'" class="m-tag">部分退款</span>
            <span :class="['status-pill', statusOf(detail.order.status).tone]">{{ statusOf(detail.order.status).label }}</span>
          </div>
        </div>

        <div v-if="detail.order.refundStatus && detail.order.refundStatus !== 'NONE'" class="detail-refund">
          <span>已退款</span>
          <b>¥{{ money(detail.order.refundedAmount || 0).int }}.{{ money(detail.order.refundedAmount || 0).dec }}</b>
          <small>退款金额以退款流水为准，库存与优惠券不回补</small>
        </div>

        <div class="detail-logistics">
          <span class="dl-label">物流</span>
          <template v-if="logistics">
            <span>{{ logistics.carrier }}</span>
            <b class="mono">{{ logistics.trackingNo }}</b>
            <em :class="logistics.status === 'DELIVERED' ? 'ok' : 'on'">{{ logistics.status === 'DELIVERED' ? '已签收' : '已发货' }}</em>
            <small>{{ formatTime(logistics.shippedAt) }} 发货</small>
          </template>
          <span v-else class="muted">商家尚未发货</span>
        </div>

        <ul class="detail-items">
          <li v-for="item in detail.items" :key="item.productName">
            <img :src="itemImage(item)" :alt="item.productName" @error="handleProductImageError($event, { productId: item.productId, name: item.productName })" />
            <div class="di-info">
              <p>{{ item.productName }}</p>
              <small>¥{{ money(item.price).int }}.{{ money(item.price).dec }} × {{ item.quantity }}</small>
            </div>
            <span class="di-amount">¥{{ money(Number(item.price) * item.quantity).int }}.{{ money(Number(item.price) * item.quantity).dec }}</span>
          </li>
        </ul>

        <dl class="detail-facts">
          <div><dt>下单时间</dt><dd>{{ formatTime(detail.order.createdAt) }}</dd></div>
          <div><dt>支付状态</dt><dd>{{ detail.order.paymentStatus === 'PAID' ? '已支付' : '未支付' }}</dd></div>
          <div v-if="detail.order.remark"><dt>订单备注</dt><dd>{{ detail.order.remark }}</dd></div>
          <div><dt>实付金额</dt><dd class="strong">¥{{ money(detail.order.totalAmount).int }}.{{ money(detail.order.totalAmount).dec }}</dd></div>
        </dl>
        <p class="detail-tip">物流为演示数据，发货后可在订单列表查看状态变化。</p>
      </div>
      <template #footer>
        <button class="m-btn m-btn--sm" @click="detailVisible = false">关闭</button>
      </template>
    </el-dialog>

    <!-- 申请开票 -->
    <el-dialog v-model="invoiceVisible" title="申请电子发票" width="460px">
      <div class="invoice-form">
        <p class="invoice-order">订单号：{{ invoiceOrder?.orderNo }}</p>
        <p class="invoice-amount">开票金额：<b>¥{{ invoiceOrder ? money(invoiceOrder.totalAmount).int + '.' + money(invoiceOrder.totalAmount).dec : '0.00' }}</b></p>
        <div class="invoice-types">
          <button :class="['type-chip', { active: invoiceForm.type === 1 }]" @click="invoiceForm.type = 1">个人 / 单位</button>
          <button :class="['type-chip', { active: invoiceForm.type === 2 }]" @click="invoiceForm.type = 2">企业</button>
        </div>
        <label class="field"><span>发票抬头</span><el-input v-model="invoiceForm.title" maxlength="128" placeholder="个人姓名或单位名称" /></label>
        <label v-if="invoiceForm.type === 2" class="field"><span>纳税人识别号</span><el-input v-model="invoiceForm.taxNo" maxlength="32" placeholder="15-20 位字母数字" /></label>
        <label class="field"><span>接收邮箱（选填）</span><el-input v-model="invoiceForm.email" maxlength="128" placeholder="用于接收电子发票" /></label>
        <p class="invoice-tip">金额取订单实付快照；一单一票，提交后不可重复申请。</p>
      </div>
      <template #footer>
        <button class="m-btn" @click="invoiceVisible = false">取消</button>
        <button class="m-btn m-btn--primary" @click="submitInvoice">提交申请</button>
      </template>
    </el-dialog>

    <!-- 发表评价 -->
    <el-dialog v-model="reviewVisible" title="评价商品" width="460px">
      <div class="review-form">
        <p class="review-goods">{{ reviewTarget?.productName }}</p>
        <div class="review-row">
          <span>评分</span>
          <el-rate v-model="reviewForm.rating" :max="5" show-text :texts="['很差', '一般', '还行', '满意', '非常满意']" />
        </div>
        <el-input v-model="reviewForm.content" type="textarea" :rows="4" maxlength="500" show-word-limit
                  placeholder="说说使用感受，例如降噪效果、佩戴舒适度" />
        <label class="review-anon"><el-checkbox v-model="reviewForm.anonymous" /> 匿名展示（仅隐藏昵称，平台仍保留归属）</label>
        <p class="review-tip">每条订单明细只能评价一次，发布后可追加一次追评。</p>
      </div>
      <template #footer>
        <button class="m-btn" @click="reviewVisible = false">取消</button>
        <button class="m-btn m-btn--primary" :disabled="reviewSubmitting" @click="submitReview">
          {{ reviewSubmitting ? '提交中…' : '发布评价' }}
        </button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.rv-banner { display: flex; align-items: center; gap: 16px; margin: 14px 0 0; padding: 12px 16px; border: 1px solid var(--brand-line); border-radius: var(--radius-m); background: var(--brand-soft); }
.rv-banner-text { display: flex; flex-direction: column; gap: 2px; }
.rv-banner-text b { font-size: 13px; color: var(--brand-dark); }
.rv-banner-text span { font-size: 12px; color: var(--ink-3); }
.rv-banner button { margin-left: auto; }
.review-goods { margin: 0 0 14px; padding: 8px 10px; border-radius: var(--radius-s); background: var(--surface-2); font-size: 13px; color: var(--ink-2); }
.review-row { display: flex; align-items: center; gap: 12px; margin-bottom: 12px; font-size: 13px; color: var(--ink-3); }
.review-anon { display: flex; align-items: center; gap: 6px; margin-top: 12px; font-size: 12px; color: var(--ink-3); }
.review-tip { margin: 10px 0 0; font-size: 11px; color: var(--ink-4); }
.orders-page { padding: 20px 0 60px; }
.page-head { display: flex; align-items: baseline; justify-content: space-between; margin-bottom: 14px; }
.page-head h1 { font-size: 24px; font-weight: 700; }
.back-link { color: var(--ink-3); font-size: 13px; }
.back-link:hover { color: var(--brand); }

.tabs { display: flex; gap: 4px; border-bottom: 1px solid var(--line); margin-bottom: 16px; }
.tab {
  display: inline-flex; align-items: center; gap: 6px; height: 42px; padding: 0 20px;
  border: 0; border-bottom: 2px solid transparent; background: none;
  color: var(--ink-2); font-size: 14px; cursor: pointer;
}
.tab:hover { color: var(--brand); }
.tab.active { border-bottom-color: var(--brand); color: var(--brand); font-weight: 600; }
.tab em { min-width: 18px; height: 18px; padding: 0 5px; border-radius: 9px; background: var(--surface-2); color: var(--ink-3); font-size: 11px; font-style: normal; line-height: 18px; text-align: center; }
.tab.active em { background: var(--brand-soft); color: var(--brand); }

.order-list { display: flex; flex-direction: column; gap: 14px; }
.order-pager { display: flex; justify-content: center; padding: 20px 0 0; }
.order-card { border: 1px solid var(--line); border-radius: var(--radius-l); background: var(--surface); overflow: hidden; }
.order-card:hover { box-shadow: var(--shadow-m); }
.order-head { display: flex; align-items: center; justify-content: space-between; padding: 12px 18px; border-bottom: 1px solid var(--line); background: var(--surface-2); }
.order-tags { display: flex; align-items: center; gap: 6px; }
.detail-refund { display: flex; align-items: center; gap: 8px; margin-top: 12px; padding: 10px 12px; border: 1px solid var(--line); border-radius: var(--radius-s); background: var(--surface-2); font-size: 13px; color: var(--ink-2); }
.detail-refund b { color: var(--ink); font-variant-numeric: tabular-nums; }
.detail-refund small { color: var(--ink-4); font-size: 11px; }
.detail-logistics { display: flex; align-items: center; gap: 10px; margin-top: 12px; padding: 10px 12px; border: 1px solid var(--line); border-radius: var(--radius-s); font-size: 13px; color: var(--ink-2); }
.detail-logistics .dl-label { color: var(--ink-4); font-size: 12px; }
.detail-logistics b { color: var(--ink); font-weight: 500; }
.detail-logistics em { padding: 1px 6px; border-radius: 8px; font-size: 11px; font-style: normal; }
.detail-logistics em.on { background: var(--brand-soft); color: var(--brand); }
.detail-logistics em.ok { background: var(--ok-soft); color: var(--ok); }
.detail-logistics small { margin-left: auto; color: var(--ink-4); font-size: 11px; }
.order-meta { display: flex; align-items: center; gap: 20px; color: var(--ink-3); font-size: 12px; }
.order-no { font-variant-numeric: tabular-nums; }
.order-time { display: inline-flex; align-items: center; gap: 4px; color: var(--ink-4); }
.status-pill { padding: 3px 9px; border-radius: var(--radius-pill); font-size: 12px; font-weight: 600; }
.status-pill.warn { background: var(--warn-soft); color: var(--warn); }
.status-pill.info { background: #eef4ff; color: #2f6feb; }
.status-pill.ai { background: var(--ai-soft); color: var(--ai); }
.status-pill.ok { background: var(--ok-soft); color: var(--ok); }
.status-pill.muted { background: var(--surface-2); color: var(--ink-4); }

.order-body { display: flex; align-items: center; justify-content: space-between; gap: 20px; padding: 16px 18px; }
.order-main { display: flex; flex-direction: column; gap: 8px; }
.order-goods { display: flex; align-items: center; gap: 10px; }
.goods-thumb { position: relative; width: 48px; height: 48px; overflow: hidden; border: 1px solid var(--line); border-radius: var(--radius-s); }
.goods-thumb img { width: 100%; height: 100%; object-fit: cover; }
.goods-thumb em { position: absolute; right: 0; bottom: 0; padding: 0 3px; background: rgba(0, 0, 0, .55); color: #fff; font-size: 10px; font-style: normal; }
.goods-desc p { max-width: 340px; overflow: hidden; color: var(--ink); font-size: 13px; text-overflow: ellipsis; white-space: nowrap; }
.goods-desc small { color: var(--ink-4); font-size: 11px; }
.order-note { color: var(--ink-3); font-size: 12px; }
.order-amount { display: flex; align-items: baseline; gap: 12px; }
.order-amount > span:first-child { color: var(--ink-4); font-size: 12px; }
.pay-state { color: var(--ink-4); font-size: 12px; }
.order-actions { display: flex; gap: 8px; flex-wrap: wrap; }

.skeleton-wrap { padding: 18px; }
.detail-head { display: flex; align-items: center; justify-content: space-between; padding-bottom: 12px; border-bottom: 1px solid var(--line); }
.detail-head .order-no { color: var(--ink-3); font-size: 12px; }
.detail-items { display: flex; flex-direction: column; gap: 10px; margin: 14px 0; }
.detail-items li { display: flex; align-items: center; gap: 12px; }
.detail-items img { width: 52px; height: 52px; object-fit: cover; border: 1px solid var(--line); border-radius: var(--radius-m); }
.di-info { flex: 1; min-width: 0; }
.di-info p { font-size: 13px; line-height: 1.5; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
.di-info small { color: var(--ink-4); font-size: 11px; }
.di-amount { font-size: 13px; font-weight: 600; }
.detail-facts { display: flex; flex-direction: column; gap: 8px; padding-top: 12px; border-top: 1px dashed var(--line-strong); }
.detail-facts > div { display: flex; justify-content: space-between; font-size: 13px; }
.detail-facts dt { color: var(--ink-3); }
.detail-facts dd { margin: 0; color: var(--ink-2); }
.detail-facts .strong { color: var(--brand); font-weight: 700; font-size: 15px; }
.detail-tip { margin-top: 12px; color: var(--ink-4); font-size: 11px; }

.invoice-form { display: flex; flex-direction: column; gap: 12px; }
.invoice-order { color: var(--ink-3); font-size: 12px; }
.invoice-amount { color: var(--ink-2); font-size: 13px; }
.invoice-amount b { color: var(--brand); font-size: 18px; }
.invoice-types { display: flex; gap: 8px; }
.type-chip { flex: 1; height: 34px; border: 1px solid var(--line-strong); border-radius: var(--radius-m); background: var(--surface); color: var(--ink-2); font-size: 13px; cursor: pointer; }
.type-chip.active { border-color: var(--brand); background: var(--brand-soft); color: var(--brand); font-weight: 600; }
.field { display: flex; flex-direction: column; gap: 6px; }
.field > span { color: var(--ink-3); font-size: 12px; }
.invoice-tip { color: var(--ink-4); font-size: 11px; line-height: 1.6; }

@media (max-width: 760px) {
  .order-body { flex-direction: column; align-items: flex-start; }
  .order-actions { width: 100%; }
  .order-meta { flex-direction: column; align-items: flex-start; gap: 4px; }
  .tabs { overflow-x: auto; }
}
</style>
