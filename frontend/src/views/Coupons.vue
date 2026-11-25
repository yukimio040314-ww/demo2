<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ArrowRight, Ticket } from '@element-plus/icons-vue'
import http from '../api/http'

type CouponVo = {
  id: number; sellerId: number; name: string; thresholdAmount: number; discountAmount: number
  totalQuantity: number; claimedQuantity: number; remaining: number; perUserLimit: number
  startAt: string; endAt: string; onSale: boolean; claimedByMe: number; claimable: boolean; reason?: string
}
type UserCouponView = {
  id: number; couponId: number; name: string; thresholdAmount: number; discountAmount: number
  status: string; expireAt: string; orderNo?: string; usedAt?: string
}

const router = useRouter()
const tab = ref<'center' | 'mine'>('center')
const coupons = ref<CouponVo[]>([])
const mine = ref<UserCouponView[]>([])
const loading = ref(false)
const claiming = ref<number | null>(null)
const statusFilter = ref('AVAILABLE')

const statusLabel: Record<string, string> = { AVAILABLE: '可用', LOCKED: '已锁定', USED: '已使用', EXPIRED: '已过期' }
const availableCount = computed(() => mine.value.filter(item => item.status === 'AVAILABLE').length)

function money(value: number) {
  const [int, dec = '00'] = Number(value || 0).toFixed(2).split('.')
  return { int, dec }
}
function dateOnly(value?: string) { return value ? String(value).replace('T', ' ').slice(0, 10) : '—' }
function soldPercent(coupon: CouponVo) {
  if (!coupon.totalQuantity) return 100
  return Math.min(100, Math.round((coupon.claimedQuantity / coupon.totalQuantity) * 100))
}

async function loadCenter() {
  loading.value = true
  try {
    const response = await http.get('/coupons')
    coupons.value = response.data?.data || []
  } catch (error: any) { ElMessage.error(error.message || '优惠券加载失败') } finally { loading.value = false }
}
async function loadMine(status = statusFilter.value) {
  loading.value = true
  try {
    const response = await http.get('/coupons/mine', { params: { status: status === 'ALL' ? undefined : status } })
    mine.value = response.data?.data || []
  } catch (error: any) { ElMessage.error(error.message || '我的优惠券加载失败') } finally { loading.value = false }
}
async function claim(coupon: CouponVo) {
  claiming.value = coupon.id
  try {
    const response = await http.post(`/coupons/${coupon.id}/claim`)
    const claimed = response.data?.data
    ElMessage.success(`已领取「${claimed?.name || coupon.name}」`)
    await loadCenter()
    if (tab.value === 'mine') await loadMine()
  } catch (error: any) { ElMessage.error(error.message || '领取失败') } finally { claiming.value = null }
}
function switchTab(value: 'center' | 'mine') {
  tab.value = value
  if (value === 'center') loadCenter()
  else loadMine()
}
function switchStatus(value: string) {
  statusFilter.value = value
  loadMine(value)
}
function useNow() { router.push('/cart') }

onMounted(async () => {
  await loadCenter()
  try {
    const response = await http.get('/coupons/mine')
    mine.value = response.data?.data || []
  } catch { mine.value = [] }
})
</script>

<template>
  <div class="coupon-page shell">
    <div class="page-head">
      <div>
        <h1>优惠券</h1>
        <p class="sub">店铺满减券，领取后在下单结算时自动推荐最优一张。券不叠加，退款不返券。</p>
      </div>
      <router-link class="back-link" to="/">继续购物<el-icon><ArrowRight /></el-icon></router-link>
    </div>

    <div class="tabs">
      <button :class="{ active: tab === 'center' }" @click="switchTab('center')">领券中心<em>{{ coupons.length }}</em></button>
      <button :class="{ active: tab === 'mine' }" @click="switchTab('mine')">我的券<em>{{ availableCount }}</em></button>
    </div>

    <!-- 领券中心 -->
    <div v-if="tab === 'center'">
      <div v-if="loading" class="coupon-grid">
        <div v-for="i in 3" :key="i" class="coupon-card skeleton-card"><div class="skeleton" style="height:96px"></div></div>
      </div>
      <div v-else-if="coupons.length" class="coupon-grid">
        <article v-for="coupon in coupons" :key="coupon.id" :class="['coupon-card', { off: !coupon.onSale }]">
          <div class="c-left">
            <div class="c-amount"><span class="symbol">¥</span>{{ money(coupon.discountAmount).int }}<span v-if="coupon.discountAmount % 1" class="dec">.{{ money(coupon.discountAmount).dec }}</span></div>
            <p class="c-threshold">满 {{ money(coupon.thresholdAmount).int }} 元可用</p>
          </div>
          <div class="c-right">
            <p class="c-title">{{ coupon.name }}</p>
            <p class="c-valid">{{ dateOnly(coupon.startAt) }} ~ {{ dateOnly(coupon.endAt) }}</p>
            <div class="c-progress"><i :style="{ width: soldPercent(coupon) + '%' }"></i></div>
            <p class="c-meta">已领 {{ coupon.claimedQuantity }} / {{ coupon.totalQuantity }} · 每人限 {{ coupon.perUserLimit }} 张</p>
            <button v-if="coupon.claimable" class="c-btn" :disabled="claiming === coupon.id" @click="claim(coupon)">
              {{ claiming === coupon.id ? '领取中…' : '立即领取' }}
            </button>
            <button v-else class="c-btn c-btn--off" disabled>{{ coupon.reason || '不可领取' }}</button>
          </div>
        </article>
      </div>
      <div v-else class="m-card">
        <div class="m-empty">
          <span class="icon"><el-icon><Ticket /></el-icon></span>
          <p>当前没有可领取的优惠券</p>
        </div>
      </div>
    </div>

    <!-- 我的券 -->
    <div v-else>
      <div class="status-tabs">
        <button v-for="item in [{ key: 'AVAILABLE', label: '可用' }, { key: 'USED', label: '已使用' }, { key: 'EXPIRED', label: '已过期' }, { key: 'ALL', label: '全部' }]"
                :key="item.key" :class="{ active: statusFilter === item.key }" @click="switchStatus(item.key)">{{ item.label }}</button>
      </div>
      <div v-if="loading" class="m-card empty-skeleton"><div class="skeleton" style="height:80px"></div></div>
      <div v-else-if="mine.length" class="mine-list">
        <article v-for="item in mine" :key="item.id" :class="['mine-card', { off: item.status !== 'AVAILABLE' }]">
          <div class="m-amount"><span class="symbol">¥</span>{{ money(item.discountAmount).int }}</div>
          <div class="m-body">
            <p class="m-title">{{ item.name }}</p>
            <p class="m-rule">满 {{ money(item.thresholdAmount).int }} 元可用 · 有效期至 {{ dateOnly(item.expireAt) }}</p>
            <p v-if="item.orderNo" class="m-order">订单 {{ item.orderNo }}</p>
          </div>
          <div class="m-side">
            <span :class="['state', item.status === 'AVAILABLE' ? 'on' : 'off']">{{ statusLabel[item.status] || item.status }}</span>
            <button v-if="item.status === 'AVAILABLE'" class="m-btn m-btn--sm" @click="useNow">去使用</button>
          </div>
        </article>
      </div>
      <div v-else class="m-card">
        <div class="m-empty">
          <span class="icon"><el-icon><Ticket /></el-icon></span>
          <p>这里还没有券</p>
          <button class="m-btn m-btn--sm" @click="switchTab('center')">去领券中心</button>
        </div>
      </div>
    </div>

    <p class="rule-note">使用规则：每单限用一张券；门槛按优惠前商品金额计算；券不找零、不兑现；订单取消后券退回，已支付订单退款不返券。</p>
  </div>
</template>

<style scoped>
.coupon-page { padding: 20px 0 60px; }
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 20px; margin-bottom: 14px; }
.page-head h1 { font-size: 24px; font-weight: 700; }
.page-head .sub { margin-top: 4px; color: var(--ink-3); font-size: 12px; }
.back-link { display: inline-flex; align-items: center; gap: 4px; color: var(--ink-3); font-size: 13px; white-space: nowrap; }
.back-link:hover { color: var(--brand); }

.tabs { display: flex; gap: 4px; margin-bottom: 16px; border-bottom: 1px solid var(--line); }
.tabs button { position: relative; padding: 10px 4px; margin-right: 24px; border: 0; background: none; color: var(--ink-2); font-size: 15px; font-weight: 500; cursor: pointer; }
.tabs button em { margin-left: 6px; padding: 0 5px; border-radius: 8px; background: var(--surface-2); color: var(--ink-3); font-size: 11px; font-style: normal; }
.tabs button.active { color: var(--ink); font-weight: 700; }
.tabs button.active::after { content: ''; position: absolute; left: 0; right: 0; bottom: -1px; height: 2px; background: var(--brand); }

.coupon-grid { display: grid; grid-template-columns: repeat(2, 1fr); gap: 14px; }
.coupon-card { display: grid; grid-template-columns: 150px 1fr; border: 1px solid var(--line); border-radius: var(--radius-l); overflow: hidden; background: var(--surface); }
.coupon-card.off { opacity: .6; }
.c-left { display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 6px; padding: 20px 12px; background: linear-gradient(160deg, #fdf3f3, #fbe9e9); border-right: 1px dashed var(--line-strong); }
.c-amount { color: var(--brand); font-size: 34px; font-weight: 800; line-height: 1; }
.c-amount .symbol { margin-right: 2px; font-size: 16px; font-weight: 700; }
.c-amount .dec { font-size: 18px; }
.c-threshold { color: var(--brand); font-size: 12px; }
.c-right { display: flex; flex-direction: column; gap: 6px; padding: 16px 18px; }
.c-title { color: var(--ink); font-size: 15px; font-weight: 600; }
.c-valid { color: var(--ink-4); font-size: 11px; }
.c-progress { height: 4px; border-radius: 2px; background: var(--surface-2); overflow: hidden; }
.c-progress i { display: block; height: 100%; background: var(--brand); }
.c-meta { color: var(--ink-3); font-size: 11px; }
.c-btn { align-self: flex-start; height: 30px; padding: 0 16px; border: 1px solid var(--brand); border-radius: 999px; background: var(--brand); color: #fff; font-size: 13px; font-weight: 600; cursor: pointer; }
.c-btn:hover { background: var(--brand-dark); }
.c-btn--off { border-color: var(--line-strong); background: var(--surface-2); color: var(--ink-4); cursor: not-allowed; }

.status-tabs { display: flex; gap: 8px; margin-bottom: 14px; }
.status-tabs button { height: 30px; padding: 0 14px; border: 1px solid var(--line-strong); border-radius: 999px; background: var(--surface); color: var(--ink-2); font-size: 12px; cursor: pointer; }
.status-tabs button.active { border-color: var(--ink); background: var(--ink); color: #fff; }

.mine-list { display: flex; flex-direction: column; gap: 10px; }
.mine-card { display: grid; grid-template-columns: 96px 1fr auto; align-items: center; gap: 16px; padding: 14px 18px; border: 1px solid var(--line); border-radius: var(--radius-l); background: var(--surface); }
.mine-card.off { opacity: .55; }
.m-amount { color: var(--brand); font-size: 26px; font-weight: 800; text-align: center; }
.m-amount .symbol { font-size: 14px; }
.m-title { color: var(--ink); font-size: 14px; font-weight: 600; }
.m-rule, .m-order { color: var(--ink-4); font-size: 11px; margin-top: 3px; }
.m-side { display: flex; align-items: center; gap: 12px; }
.state { padding: 2px 8px; border-radius: 999px; font-size: 11px; }
.state.on { background: var(--brand-soft); color: var(--brand); }
.state.off { background: var(--surface-2); color: var(--ink-4); }

.rule-note { margin-top: 18px; color: var(--ink-4); font-size: 11px; line-height: 1.7; }
.empty-skeleton { padding: 20px; }

@media (max-width: 900px) {
  .coupon-grid { grid-template-columns: 1fr; }
}
</style>
