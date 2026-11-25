<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { ArrowRight, Delete, ShoppingCart } from '@element-plus/icons-vue'
import { useRouter } from 'vue-router'
import http from '../api/http'
import { handleProductImageError, resolveProductImage } from '../utils/productImages'

type CartItem = { id: number; productId: number; productName: string; image?: string; price: number; quantity: number; selected: number; stock: number; subtotal: number }
type Address = { id: number; receiver: string; phone: string; province: string; city: string; district: string; detail: string; isDefault: number }
type CouponOption = { userCouponId: number; name: string; thresholdAmount: number; discountAmount: number; usable: boolean; reason?: string }
type Preview = { originalAmount: number; discountAmount: number; payableAmount: number; bestUserCouponId?: number; coupons: CouponOption[] }

const router = useRouter()
const items = ref<CartItem[]>([])
const addresses = ref<Address[]>([])
const loading = ref(false)
const checkoutVisible = ref(false)
const addressId = ref<number>()
const remark = ref('')
const requestNo = ref('')
/* 优惠券：金额一律以服务端试算为准，前端只负责展示与选择 */
const preview = ref<Preview | null>(null)
const userCouponId = ref<number | null>(null)
const couponOpen = ref(false)
const previewLoading = ref(false)
const usableCoupons = computed(() => (preview.value?.coupons || []).filter(item => item.usable))
const payable = computed(() => preview.value?.payableAmount ?? total.value)
const discount = computed(() => preview.value?.discountAmount ?? 0)

const selected = computed(() => items.value.filter(item => item.selected === 1))
const total = computed(() => selected.value.reduce((sum, item) => sum + Number(item.subtotal), 0))
const count = computed(() => selected.value.reduce((sum, item) => sum + item.quantity, 0))
const allSelected = computed(() => items.value.length > 0 && items.value.every(item => item.selected === 1))
const currentAddress = computed(() => addresses.value.find(item => item.id === addressId.value))

function money(value: number) {
  const [int, dec = '00'] = Number(value || 0).toFixed(2).split('.')
  return { int: int.replace(/\B(?=(\d{3})+(?!\d))/g, ','), dec }
}
async function loadCart() {
  loading.value = true
  try {
    const response = await http.get('/cart')
    items.value = (response.data?.data || []).map((item: any) => ({ ...item, image: resolveProductImage({ productId: item.productId, name: item.productName, mainImage: item.image }) }))
  } catch (error: any) {
    ElMessage.error(error.message || '购物车加载失败')
  } finally { loading.value = false }
}
async function updateQuantity(item: CartItem, quantity: number) {
  if (quantity < 1 || quantity > item.stock) return
  try {
    const response = await http.put(`/cart/${item.id}`, { quantity })
    Object.assign(item, response.data.data)
  } catch (error: any) { ElMessage.error(error.message || '数量更新失败') }
}
async function toggle(item: CartItem, value: boolean) {
  try {
    await http.put(`/cart/${item.id}/selected`, null, { params: { value } })
    item.selected = value ? 1 : 0
  } catch (error: any) { ElMessage.error(error.message || '选择状态更新失败') }
}
async function toggleAll(value: boolean) { await Promise.all(items.value.map(item => toggle(item, value))) }
async function remove(item: CartItem) {
  try {
    await http.delete(`/cart/${item.id}`)
    items.value = items.value.filter(row => row.id !== item.id)
    ElMessage.success('已移出购物车')
  } catch (error: any) { ElMessage.error(error.message || '删除失败') }
}
async function openCheckout() {
  if (!selected.value.length) { ElMessage.info('请先选择要结算的商品'); return }
  try {
    const response = await http.get('/users/addresses')
    addresses.value = response.data?.data || []
    if (!addresses.value.length) { ElMessage.warning('请先添加收货地址'); router.push('/profile'); return }
    addressId.value = addresses.value.find(item => item.isDefault === 1)?.id || addresses.value[0]?.id
    remark.value = ''
    requestNo.value = crypto.randomUUID()
    userCouponId.value = null
    couponOpen.value = false
    checkoutVisible.value = true
    await loadPreview()
    // 默认推荐优惠最大的可用券，用户可改选或取消
    if (preview.value?.bestUserCouponId) {
      userCouponId.value = preview.value.bestUserCouponId
      await loadPreview()
    }
  } catch (error: any) { ElMessage.error(error.message || '收货地址加载失败') }
}
async function loadPreview() {
  previewLoading.value = true
  try {
    const response = await http.get('/orders/preview/from-cart', { params: { userCouponId: userCouponId.value ?? undefined } })
    preview.value = response.data?.data || null
  } catch (error: any) {
    ElMessage.warning(error.message || '试算失败，已按商品原价结算')
    preview.value = null
  } finally { previewLoading.value = false }
}
async function openCoupons() {
  if (!preview.value) await loadPreview()
  couponOpen.value = !couponOpen.value
}
async function chooseCoupon(id: number | null) {
  userCouponId.value = id
  await loadPreview()
  couponOpen.value = false
}
async function submitOrder() {
  if (!addressId.value) { ElMessage.warning('请选择收货地址'); return }
  try {
    await http.post('/orders/from-cart', {
      requestNo: requestNo.value, addressId: addressId.value, remark: remark.value,
      userCouponId: userCouponId.value ?? undefined
    })
    ElMessage.success('订单创建成功')
    checkoutVisible.value = false
    await loadCart()
    router.push('/orders')
  } catch (error: any) {
    ElMessage.error(error.message || '下单失败')
    await loadPreview()
  }
}
onMounted(loadCart)
</script>

<template>
  <div class="cart-page shell">
    <div class="page-head">
      <h1>购物车<small>{{ items.length }} 件商品</small></h1>
      <router-link class="back-link" to="/">继续购物<el-icon><ArrowRight /></el-icon></router-link>
    </div>

    <div v-if="loading" class="m-card empty-skeleton">
      <div v-for="i in 3" :key="i" class="skeleton" style="height: 92px; margin-bottom: 12px"></div>
    </div>

    <div v-else-if="!items.length" class="m-card">
      <div class="m-empty">
        <span class="icon"><el-icon><ShoppingCart /></el-icon></span>
        <p>购物车还是空的，去挑点好东西</p>
        <button class="m-btn m-btn--primary m-btn--sm" @click="router.push('/')">浏览商品</button>
      </div>
    </div>

    <template v-else>
      <!-- 表头 -->
      <div class="cart-head">
        <label class="cell-check">
          <input type="checkbox" :checked="allSelected" @change="toggleAll(($event.target as HTMLInputElement).checked)" />
          <span>全选</span>
        </label>
        <span class="cell-product">商品信息</span>
        <span class="cell-price">单价</span>
        <span class="cell-qty">数量</span>
        <span class="cell-sub">小计</span>
        <span class="cell-op">操作</span>
      </div>

      <div class="cart-list m-card">
        <div v-for="item in items" :key="item.id" class="cart-row">
          <label class="cell-check">
            <input type="checkbox" :checked="item.selected === 1" @change="toggle(item, ($event.target as HTMLInputElement).checked)" />
          </label>

          <div class="cell-product">
            <router-link :to="`/products/${item.productId}`" class="cart-media">
              <img :src="item.image" :alt="item.productName" @error="handleProductImageError($event, { productId: item.productId, name: item.productName })" />
            </router-link>
            <div class="cart-info">
              <router-link :to="`/products/${item.productId}`" class="cart-name">{{ item.productName }}</router-link>
              <div class="cart-tags">
                <span class="m-tag">包邮</span>
                <span class="m-tag">7 天无理由</span>
                <span v-if="item.stock <= 5" class="m-tag m-tag--soft">仅剩 {{ item.stock }} 件</span>
              </div>
            </div>
          </div>

          <span class="cell-price">
            <span class="m-price m-price--sm m-price--muted"><span class="symbol">¥</span><span class="int">{{ money(item.price).int }}</span><span class="dec">.{{ money(item.price).dec }}</span></span>
          </span>

          <span class="cell-qty">
            <el-input-number :model-value="item.quantity" :min="1" :max="item.stock" size="small" @change="(value: number | undefined) => updateQuantity(item, Number(value || 1))" />
          </span>

          <span class="cell-sub">
            <span class="m-price m-price--sm"><span class="symbol">¥</span><span class="int">{{ money(item.subtotal).int }}</span><span class="dec">.{{ money(item.subtotal).dec }}</span></span>
          </span>

          <span class="cell-op">
            <button class="remove-btn" title="移出购物车" @click="remove(item)"><el-icon><Delete /></el-icon></button>
          </span>
        </div>
      </div>

      <!-- 结算栏 -->
      <div class="settle-bar">
        <label class="cell-check">
          <input type="checkbox" :checked="allSelected" @change="toggleAll(($event.target as HTMLInputElement).checked)" />
          <span>全选</span>
        </label>
        <button class="bar-link" @click="items.filter(i => i.selected === 1).forEach(remove)">删除选中</button>
        <div class="bar-summary">
          <span>已选 <b>{{ count }}</b> 件</span>
          <span class="bar-total">合计：<span class="m-price m-price--md"><span class="symbol">¥</span><span class="int">{{ money(total).int }}</span><span class="dec">.{{ money(total).dec }}</span></span></span>
          <button class="m-btn m-btn--primary m-btn--lg" :disabled="!selected.length" @click="openCheckout">去结算</button>
        </div>
      </div>
    </template>

    <!-- 结算弹窗 -->
    <el-dialog v-model="checkoutVisible" title="确认订单" width="520px" :close-on-click-modal="false">
      <div class="checkout">
        <p class="checkout-label">收货地址</p>
        <div class="address-options">
          <label v-for="address in addresses" :key="address.id" :class="['address-option', { active: addressId === address.id }]">
            <input v-model="addressId" type="radio" :value="address.id" />
            <span class="addr-main">
              <b>{{ address.receiver }}</b>
              <em>{{ address.phone }}</em>
              <span v-if="address.isDefault === 1" class="m-tag m-tag--soft">默认</span>
              <small>{{ address.province }}{{ address.city }}{{ address.district }}{{ address.detail }}</small>
            </span>
          </label>
        </div>
        <p class="checkout-label">优惠券</p>
        <div class="coupon-select">
          <button class="coupon-trigger" @click="openCoupons">
            <span v-if="discount > 0" class="c-on">已优惠 ¥{{ money(discount).int }}.{{ money(discount).dec }}</span>
            <span v-else>不使用优惠券</span>
            <small>{{ usableCoupons.length }} 张可用 · {{ couponOpen ? '收起' : '选择' }}</small>
          </button>
          <div v-if="couponOpen" class="coupon-panel">
            <p v-if="previewLoading" class="coupon-empty">试算中…</p>
            <template v-else>
              <button :class="['coupon-option', { active: userCouponId === null }]" @click="chooseCoupon(null)">
                <span class="c-name">不使用优惠券</span>
              </button>
              <button v-for="item in preview?.coupons || []" :key="item.userCouponId"
                      :class="['coupon-option', { active: userCouponId === item.userCouponId, disabled: !item.usable }]"
                      :disabled="!item.usable" @click="chooseCoupon(item.userCouponId)">
                <span class="c-name">{{ item.name }}</span>
                <span class="c-rule">满 {{ item.thresholdAmount }} 元可用</span>
                <span class="c-value">-¥{{ item.discountAmount }}</span>
                <small v-if="!item.usable" class="c-reason">{{ item.reason }}</small>
              </button>
              <p v-if="!preview?.coupons?.length" class="coupon-empty">
                暂无优惠券，<router-link to="/coupons">去领券中心</router-link>
              </p>
            </template>
          </div>
        </div>
        <p class="checkout-label">订单备注</p>
        <el-input v-model="remark" type="textarea" :rows="2" maxlength="120" show-word-limit placeholder="选填，可备注配送要求" />
        <div class="checkout-summary">
          <span>共 {{ count }} 件商品</span>
          <span class="sum-line">商品金额 ¥{{ money(preview?.originalAmount ?? total).int }}.{{ money(preview?.originalAmount ?? total).dec }}</span>
          <span v-if="discount > 0" class="sum-cut">券优惠 -¥{{ money(discount).int }}.{{ money(discount).dec }}</span>
          <span>应付：<b>¥{{ money(payable).int }}.{{ money(payable).dec }}</b></span>
        </div>
        <p v-if="currentAddress" class="checkout-tip">将配送至：{{ currentAddress.province }}{{ currentAddress.city }}{{ currentAddress.district }}{{ currentAddress.detail }}</p>
      </div>
      <template #footer>
        <button class="m-btn" @click="checkoutVisible = false">取消</button>
        <button class="m-btn m-btn--primary" @click="submitOrder">提交订单</button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.cart-page { padding: 20px 0 60px; }
.page-head { display: flex; align-items: baseline; justify-content: space-between; margin-bottom: 14px; }
.page-head h1 { display: flex; align-items: baseline; gap: 10px; font-size: 24px; font-weight: 700; }
.page-head h1 small { color: var(--ink-4); font-size: 12px; font-weight: 400; }
.back-link { display: inline-flex; align-items: center; gap: 4px; color: var(--ink-3); font-size: 13px; }
.back-link:hover { color: var(--brand); }

.cart-head, .cart-row {
  display: grid;
  grid-template-columns: 84px minmax(0, 1fr) 110px 130px 110px 70px;
  align-items: center;
  gap: 8px;
}
.cart-head { padding: 12px 18px; color: var(--ink-4); font-size: 12px; }
.cart-head .cell-price, .cart-head .cell-sub { text-align: right; }
.cart-list { overflow: hidden; }
.cart-row { padding: 16px 18px; border-bottom: 1px solid var(--line); }
.cart-row:last-child { border-bottom: 0; }
.cart-row:hover { background: var(--surface-2); }

.cell-check { display: flex; align-items: center; gap: 8px; color: var(--ink-3); font-size: 13px; cursor: pointer; }
.cell-check input { width: 16px; height: 16px; accent-color: var(--brand); cursor: pointer; }
.cell-product { display: flex; align-items: center; gap: 12px; min-width: 0; }
.cart-media { width: 72px; height: 72px; flex: none; overflow: hidden; border: 1px solid var(--line); border-radius: var(--radius-m); background: var(--surface-2); }
.cart-media img { width: 100%; height: 100%; object-fit: cover; }
.cart-info { min-width: 0; }
.cart-name { display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; font-size: 14px; font-weight: 500; line-height: 1.5; }
.cart-name:hover { color: var(--brand); }
.cart-tags { display: flex; flex-wrap: wrap; gap: 4px; margin-top: 6px; }
.cell-price, .cell-sub { font-size: 13px; text-align: right; }
.cell-qty { width: 120px; }
.cell-op { text-align: right; }
.remove-btn { display: inline-grid; place-items: center; width: 30px; height: 30px; border: 1px solid transparent; border-radius: var(--radius-m); background: none; color: var(--ink-4); cursor: pointer; }
.remove-btn:hover { border-color: var(--brand-line); background: var(--brand-soft); color: var(--brand); }

.settle-bar {
  position: sticky; bottom: 12px; z-index: 5;
  display: flex; align-items: center; gap: 16px; margin-top: 14px; padding: 14px 18px;
  border: 1px solid var(--line); border-radius: var(--radius-l); background: var(--surface); box-shadow: var(--shadow-m);
}
.bar-link { border: 0; background: none; color: var(--ink-3); font-size: 12px; cursor: pointer; }
.bar-link:hover { color: var(--brand); }
.bar-summary { display: flex; align-items: center; gap: 22px; margin-left: auto; }
.bar-summary > span { color: var(--ink-3); font-size: 13px; }
.bar-summary b { color: var(--ink); }
.bar-total { display: inline-flex; align-items: baseline; gap: 4px; }
.settle-bar .m-btn { min-width: 150px; }

.checkout-label { margin: 4px 0 8px; color: var(--ink-3); font-size: 12px; }
.address-options { display: flex; flex-direction: column; gap: 8px; margin-bottom: 16px; max-height: 190px; overflow-y: auto; }
.address-option { display: flex; gap: 10px; padding: 12px; border: 1px solid var(--line); border-radius: var(--radius-m); cursor: pointer; }
.address-option.active { border-color: var(--brand); background: var(--brand-soft); }
.address-option input { margin-top: 3px; accent-color: var(--brand); }
.addr-main { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; font-size: 13px; }
.addr-main em { color: var(--ink-3); font-style: normal; font-size: 12px; }
.addr-main small { width: 100%; color: var(--ink-3); font-size: 12px; }
.coupon-select { margin-bottom: 12px; }
.coupon-trigger { display: flex; align-items: center; justify-content: space-between; width: 100%; height: 40px; padding: 0 12px; border: 1px solid var(--line-strong); border-radius: var(--radius-m); background: var(--surface); color: var(--ink-2); font-size: 13px; cursor: pointer; }
.coupon-trigger:hover { border-color: var(--brand); }
.coupon-trigger .c-on { color: var(--brand); font-weight: 600; }
.coupon-trigger small { color: var(--ink-4); font-size: 12px; }
.coupon-panel { margin-top: 8px; border: 1px solid var(--line); border-radius: var(--radius-m); overflow: hidden; max-height: 220px; overflow-y: auto; }
.coupon-option { display: grid; grid-template-columns: 1fr auto; gap: 2px 10px; width: 100%; padding: 10px 12px; border: 0; border-bottom: 1px solid var(--line); background: var(--surface); text-align: left; cursor: pointer; }
.coupon-option:last-child { border-bottom: 0; }
.coupon-option:hover { background: var(--surface-2); }
.coupon-option.active { background: var(--brand-soft); box-shadow: inset 0 0 0 1px var(--brand); }
.coupon-option.disabled { cursor: not-allowed; opacity: .55; }
.coupon-option .c-name { color: var(--ink); font-size: 13px; font-weight: 600; }
.coupon-option .c-rule { grid-column: 1; color: var(--ink-4); font-size: 11px; }
.coupon-option .c-value { grid-row: 1; grid-column: 2; color: var(--brand); font-size: 15px; font-weight: 700; }
.coupon-option .c-reason { grid-column: 1 / -1; color: var(--ink-4); font-size: 11px; }
.coupon-empty { padding: 14px; color: var(--ink-4); font-size: 12px; text-align: center; }
.coupon-empty a { color: var(--brand); }
.checkout-summary { display: flex; align-items: baseline; justify-content: space-between; margin-top: 16px; padding-top: 12px; border-top: 1px dashed var(--line-strong); color: var(--ink-2); font-size: 13px; }
.checkout-summary b { color: var(--brand); font-size: 20px; }
.checkout-tip { margin-top: 8px; color: var(--ink-4); font-size: 11px; }

.empty-skeleton { padding: 18px; }

@media (max-width: 900px) {
  .cart-head { display: none; }
  .cart-row { grid-template-columns: 28px 1fr; grid-template-areas: "check product" ". price" ". qty" ". sub"; gap: 10px 12px; }
  .cart-row .cell-check { grid-area: check; }
  .cart-row .cell-product { grid-area: product; }
  .cart-row .cell-price { grid-area: price; }
  .cart-row .cell-qty { grid-area: qty; }
  .cart-row .cell-sub { grid-area: sub; }
  .cart-row .cell-op { position: absolute; right: 12px; }
  .settle-bar { flex-wrap: wrap; gap: 10px; }
  .bar-summary { width: 100%; justify-content: space-between; }
}
</style>
