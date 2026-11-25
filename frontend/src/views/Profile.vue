<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Delete, Edit, Location, Plus, Star } from '@element-plus/icons-vue'
import { useRouter } from 'vue-router'
import http from '../api/http'
import { handleProductImageError, resolveProductImage } from '../utils/productImages'

type Profile = { id: number; username: string; nickname: string; role: string; phone?: string; email?: string }
type Address = { id?: number; receiver: string; phone: string; province: string; city: string; district: string; detail: string; isDefault: number }
/** 收藏与足迹共用：都是商品快照 + 是否可购买。 */
type Interest = {
  productId: number; name: string; brand?: string; mainImage?: string; price: number
  stock: number; available: boolean; viewCount?: number; lastViewedAt?: string
}
/** 积分（支付成功后按消费金额发放）与站内消息（订单创建/支付成功）。 */
type PointsSummary = { points: number; totalEarned: number; recent: { orderNo: string; points: number; createdAt: string }[] }
type InboxItem = { id: number; orderNo: string; type: string; content: string; read: boolean; createdAt: string }
type Inbox = { unread: number; items: InboxItem[] }
type Shop = { id: number; name: string; description?: string; status: string; auditRemark?: string; createdAt: string }

const router = useRouter()
const profile = reactive<Profile>({ id: 0, username: '', nickname: '', role: 'BUYER', phone: '', email: '' })
const addresses = ref<Address[]>([])
const favorites = ref<Interest[]>([])
const footprints = ref<Interest[]>([])
const favoriteTotal = ref(0)
const footprintTotal = ref(0)
const personalization = ref(true)
const points = ref<PointsSummary>({ points: 0, totalEarned: 0, recent: [] })
const inbox = ref<Inbox>({ unread: 0, items: [] })
const shop = ref<Shop | null>(null)
const shopForm = reactive({ name: '', description: '' })
const shopSubmitting = ref(false)
const loading = ref(false)
const addressVisible = ref(false)
const editingId = ref<number>()
const addressForm = reactive<Address>({ receiver: '', phone: '', province: '', city: '', district: '', detail: '', isDefault: 0 })
const roleLabel: Record<string, string> = { BUYER: '买家', SELLER: '商家', ADMIN: '管理员' }

async function load() {
  loading.value = true
  try {
    const [userResponse, addressResponse, favoriteResponse, footprintResponse, prefResponse, pointsResponse, inboxResponse, shopResponse] = await Promise.all([
      http.get('/users/me'), http.get('/users/addresses'),
      http.get('/favorites', { params: { page: 1, size: 20 } }),
      http.get('/footprints', { params: { page: 1, size: 20 } }),
      http.get('/footprints/personalization'),
      http.get('/users/me/points'),
      http.get('/notifications', { params: { limit: 8 } }),
      http.get('/shop/mine').catch(() => null)
    ])
    Object.assign(profile, userResponse.data?.data || {})
    addresses.value = addressResponse.data?.data || []
    favorites.value = favoriteResponse.data?.data?.records || []
    favoriteTotal.value = favoriteResponse.data?.data?.total || 0
    footprints.value = footprintResponse.data?.data?.records || []
    footprintTotal.value = footprintResponse.data?.data?.total || 0
    personalization.value = prefResponse.data?.data !== false
    points.value = pointsResponse.data?.data || { points: 0, totalEarned: 0, recent: [] }
    inbox.value = inboxResponse.data?.data || { unread: 0, items: [] }
    const shopData = shopResponse?.data?.data
    shop.value = shopData?.shop || null
    // 审核通过后库里的角色已经是 SELLER，这里同步本地身份，省掉重新登录
    if (shopData?.role && shopData.role !== localStorage.getItem('mall_role')) {
      localStorage.setItem('mall_role', shopData.role)
      profile.role = shopData.role
    }
  } catch (error: any) { ElMessage.error(error.message || '个人信息加载失败') } finally { loading.value = false }
}
const noticeLabel: Record<string, string> = { ORDER_CREATED: '待支付', ORDER_PAID: '已支付', ORDER_SHIPPED: '已发货' }
async function readNotice(item: InboxItem) {
  if (item.read) return
  try {
    await http.post(`/notifications/${item.id}/read`)
    item.read = true
    inbox.value.unread = Math.max(0, inbox.value.unread - 1)
  } catch (error: any) { ElMessage.error(error.message || '标记已读失败') }
}
async function applyShop() {
  if (!shopForm.name.trim()) { ElMessage.warning('请填写店铺名称'); return }
  shopSubmitting.value = true
  try {
    const response = await http.post('/shop/apply', {
      name: shopForm.name.trim(),
      description: shopForm.description.trim() || null
    })
    shop.value = response.data?.data?.shop || null
    ElMessage.success('申请已提交，等待平台审核')
  } catch (error: any) {
    ElMessage.error(error.message || '申请提交失败')
  } finally {
    shopSubmitting.value = false
  }
}
async function readAllNotices() {
  try {
    const response = await http.post('/notifications/read-all')
    inbox.value.items.forEach(item => { item.read = true })
    inbox.value.unread = 0
    ElMessage.success(`已标记 ${response.data?.data?.updated ?? 0} 条为已读`)
  } catch (error: any) { ElMessage.error(error.message || '操作失败') }
}
async function saveProfile() {
  try {
    const response = await http.put('/users/me', { nickname: profile.nickname, phone: profile.phone || '', email: profile.email || '' })
    Object.assign(profile, response.data?.data || {})
    ElMessage.success('个人资料已更新')
  } catch (error: any) { ElMessage.error(error.message || '保存失败') }
}
function openAddress(address?: Address) {
  editingId.value = address?.id
  Object.assign(addressForm, address || { receiver: '', phone: '', province: '', city: '', district: '', detail: '', isDefault: 0 })
  addressVisible.value = true
}
async function saveAddress() {
  try {
    const response = await http.post('/users/addresses', addressForm, { params: editingId.value ? { id: editingId.value } : {} })
    const saved = response.data?.data
    const index = addresses.value.findIndex(item => item.id === saved.id)
    if (index >= 0) addresses.value[index] = saved
    else addresses.value.unshift(saved)
    addressVisible.value = false
    ElMessage.success('地址已保存')
  } catch (error: any) { ElMessage.error(error.message || '地址保存失败') }
}
async function removeAddress(address: Address) {
  try {
    await http.delete(`/users/addresses/${address.id}`)
    addresses.value = addresses.value.filter(item => item.id !== address.id)
    ElMessage.success('地址已删除')
  } catch (error: any) { ElMessage.error(error.message || '删除失败') }
}
async function removeFavorite(item: Interest) {
  try {
    await http.delete(`/favorites/${item.productId}`)
    favorites.value = favorites.value.filter(entry => entry.productId !== item.productId)
    favoriteTotal.value = Math.max(0, favoriteTotal.value - 1)
    ElMessage.success('已取消收藏')
  } catch (error: any) { ElMessage.error(error.message || '操作失败') }
}
async function removeFootprint(item: Interest) {
  try {
    await http.delete(`/footprints/${item.productId}`)
    footprints.value = footprints.value.filter(entry => entry.productId !== item.productId)
    footprintTotal.value = Math.max(0, footprintTotal.value - 1)
  } catch (error: any) { ElMessage.error(error.message || '删除失败') }
}
async function clearFootprints() {
  try {
    await ElMessageBox.confirm('清空后足迹与对应的浏览行为都会删除，个性化推荐将退回热门榜。', '清空浏览足迹', { type: 'warning', confirmButtonText: '清空', cancelButtonText: '取消' })
  } catch { return }
  try {
    await http.delete('/footprints')
    footprints.value = []
    footprintTotal.value = 0
    ElMessage.success('浏览足迹已清空')
  } catch (error: any) { ElMessage.error(error.message || '清空失败') }
}
async function updatePersonalization(value: boolean | string | number) {
  const enabled = value === true
  try {
    await http.put('/footprints/personalization', null, { params: { enabled } })
    ElMessage.success(enabled ? '已开启个性化推荐' : '已关闭，推荐改用热门榜')
  } catch (error: any) {
    personalization.value = !enabled
    ElMessage.error(error.message || '设置失败')
  }
}
onMounted(load)
</script>

<template>
  <div v-loading="loading" class="profile-page shell">
    <div class="page-head">
      <h1>个人中心</h1>
      <span class="head-note">管理你的账户资料与收货地址</span>
    </div>

    <div class="profile-layout">
      <!-- 账户侧栏 -->
      <aside class="account-card">
        <div class="avatar">{{ (profile.nickname || profile.username || 'U').slice(0, 1) }}</div>
        <b class="account-name">{{ profile.nickname || profile.username || '未登录用户' }}</b>
        <span class="m-tag m-tag--soft">{{ roleLabel[profile.role] || profile.role }}</span>
        <small class="account-id">账号 ID · {{ profile.id }}</small>

        <nav class="account-nav">
          <button class="active">账户资料</button>
          <button @click="router.push('/orders')">我的订单</button>
          <button @click="router.push('/cart')">购物车</button>
          <button v-if="['ADMIN', 'SELLER'].includes(profile.role)" @click="router.push('/workspace')">工作台</button>
        </nav>

        <div class="account-foot">
          <b>{{ addresses.length }}</b><small>已保存收货地址</small>
        </div>
        <div class="account-foot account-foot--plain">
          <b>{{ points.points }}</b><small>可用积分 · 累计 {{ points.totalEarned }}</small>
        </div>
      </aside>

      <!-- 内容区 -->
      <div class="profile-main">
        <section class="m-card block">
          <div class="m-panel-head">
            <h2>积分与消息</h2>
            <button v-if="inbox.unread > 0" class="m-btn m-btn--sm" @click="readAllNotices">全部已读（{{ inbox.unread }}）</button>
          </div>
          <div class="block-body points-row">
            <div class="points-card">
              <span>可用积分</span>
              <b>{{ points.points }}</b>
              <small>消费 10 元得 1 分 · 累计获得 {{ points.totalEarned }}</small>
            </div>
            <ul class="points-ledger">
              <li v-for="entry in points.recent" :key="entry.orderNo">
                <span>{{ entry.orderNo }}</span>
                <em :class="{ plus: entry.points > 0 }">{{ entry.points > 0 ? '+' : '' }}{{ entry.points }}</em>
              </li>
              <li v-if="!points.recent.length" class="muted">还没有积分记录，支付成功后会按金额发放</li>
            </ul>
          </div>
          <ul class="notice-list">
            <li v-for="item in inbox.items" :key="item.id" :class="{ unread: !item.read }" @click="readNotice(item)">
              <span class="m-tag m-tag--soft">{{ noticeLabel[item.type] || item.type }}</span>
              <span class="notice-text">{{ item.content }}</span>
              <small>{{ (item.createdAt || '').replace('T', ' ').slice(0, 16) }}</small>
            </li>
            <li v-if="!inbox.items.length" class="muted">暂时没有站内消息</li>
          </ul>
        </section>

        <section v-if="profile.role === 'BUYER' || shop" class="m-card block">
          <div class="m-panel-head">
            <h2>我要开店</h2>
            <span class="panel-hint">审核通过后即可发布商品</span>
          </div>
          <div class="block-body">
            <template v-if="shop?.status === 'PENDING'">
              <p class="shop-state">店铺「{{ shop.name }}」正在审核中，通过后这里会出现工作台入口。</p>
            </template>
            <template v-else-if="shop?.status === 'ACTIVE'">
              <p class="shop-state">店铺「{{ shop.name }}」已开通，现在可以发布商品并处理订单。</p>
              <button class="m-btn m-btn--primary m-btn--sm" @click="router.push('/workspace')">进入商家工作台</button>
            </template>
            <template v-else>
              <p v-if="shop?.status === 'REJECTED'" class="shop-state warn">
                上次申请未通过：{{ shop.auditRemark || '平台未填写原因' }}
              </p>
              <div class="form-grid">
                <label class="field">
                  <span>店铺名称</span>
                  <el-input v-model="shopForm.name" maxlength="64" placeholder="例如：声谷数码旗舰店" />
                </label>
                <label class="field">
                  <span>店铺简介</span>
                  <el-input v-model="shopForm.description" maxlength="120" placeholder="一句话介绍主营品类，可不填" />
                </label>
              </div>
              <button class="m-btn m-btn--primary m-btn--sm" :disabled="shopSubmitting" @click="applyShop">
                {{ shop?.status === 'REJECTED' ? '重新提交申请' : '提交开店申请' }}
              </button>
            </template>
          </div>
        </section>

        <section class="m-card block">
          <div class="m-panel-head">
            <h2>账户资料</h2>
            <span class="panel-hint">修改后即时生效</span>
          </div>
          <div class="block-body form-grid">
            <label class="field">
              <span>登录账号</span>
              <el-input v-model="profile.username" disabled />
            </label>
            <label class="field">
              <span>昵称</span>
              <el-input v-model="profile.nickname" maxlength="64" />
            </label>
            <label class="field">
              <span>手机号</span>
              <el-input v-model="profile.phone" maxlength="20" placeholder="用于接收订单通知" />
            </label>
            <label class="field">
              <span>邮箱</span>
              <el-input v-model="profile.email" maxlength="128" placeholder="用于接收售后进度" />
            </label>
          </div>
          <div class="block-foot">
            <button class="m-btn m-btn--primary" @click="saveProfile">保存修改</button>
          </div>
        </section>

        <section class="m-card block">
          <div class="m-panel-head">
            <h2>收货地址</h2>
            <button class="m-btn m-btn--sm" @click="openAddress()"><el-icon><Plus /></el-icon>新增地址</button>
          </div>

          <div v-if="!addresses.length" class="m-empty small">
            <span class="icon"><el-icon><Location /></el-icon></span>
            <p>还没有收货地址，添加后才能下单</p>
          </div>

          <ul v-else class="address-list">
            <li v-for="address in addresses" :key="address.id" class="address-item">
              <div class="addr-head">
                <b>{{ address.receiver }}</b>
                <span class="addr-phone">{{ address.phone }}</span>
                <span v-if="address.isDefault === 1" class="m-tag m-tag--soft">默认地址</span>
              </div>
              <p class="addr-detail">{{ address.province }}{{ address.city }}{{ address.district }}{{ address.detail }}</p>
              <div class="addr-actions">
                <button class="link-btn" @click="openAddress(address)"><el-icon><Edit /></el-icon>编辑</button>
                <button class="link-btn danger" @click="removeAddress(address)"><el-icon><Delete /></el-icon>删除</button>
              </div>
            </li>
          </ul>
        </section>

        <section class="m-card block">
          <div class="m-panel-head">
            <h2>我的收藏</h2>
            <span class="panel-hint">共 {{ favoriteTotal }} 件 · 下架商品仍保留</span>
          </div>
          <div v-if="!favorites.length" class="m-empty small">
            <span class="icon"><el-icon><Star /></el-icon></span>
            <p>还没有收藏商品，在商品详情页点「收藏商品」即可</p>
          </div>
          <ul v-else class="interest-grid">
            <li v-for="item in favorites" :key="item.productId" class="interest-card">
              <img class="interest-thumb" :src="resolveProductImage(item)" :alt="item.name"
                   @error="handleProductImageError($event, item)" @click="router.push(`/products/${item.productId}`)" />
              <div class="interest-body">
                <b class="interest-name" @click="router.push(`/products/${item.productId}`)">{{ item.name }}</b>
                <span class="interest-price">¥{{ Number(item.price).toFixed(2) }}</span>
                <span v-if="!item.available" class="m-tag m-tag--soft">已下架或售罄</span>
                <button class="link-btn danger" @click="removeFavorite(item)"><el-icon><Delete /></el-icon>取消收藏</button>
              </div>
            </li>
          </ul>
        </section>

        <section class="m-card block">
          <div class="m-panel-head">
            <h2>浏览足迹</h2>
            <div class="head-tools">
              <label class="switch-inline">
                <el-switch v-model="personalization" size="small" @change="updatePersonalization" />
                <span>个性化推荐</span>
              </label>
              <button v-if="footprints.length" class="link-btn danger" @click="clearFootprints">
                <el-icon><Delete /></el-icon>清空足迹
              </button>
            </div>
          </div>
          <div v-if="!footprints.length" class="m-empty small">
            <span class="icon"><el-icon><Star /></el-icon></span>
            <p>最近 90 天还没有浏览记录</p>
          </div>
          <template v-else>
            <p class="interest-note">保留最近 90 天、最多 100 条（当前 {{ footprintTotal }} 条）；关闭个性化后推荐改用热门榜。</p>
            <ul class="interest-grid">
              <li v-for="item in footprints" :key="item.productId" class="interest-card">
                <img class="interest-thumb" :src="resolveProductImage(item)" :alt="item.name"
                     @error="handleProductImageError($event, item)" @click="router.push(`/products/${item.productId}`)" />
                <div class="interest-body">
                  <b class="interest-name" @click="router.push(`/products/${item.productId}`)">{{ item.name }}</b>
                  <span class="interest-price">¥{{ Number(item.price).toFixed(2) }}</span>
                  <small class="interest-meta">浏览 {{ item.viewCount }} 次</small>
                  <span v-if="!item.available" class="m-tag m-tag--soft">已下架或售罄</span>
                  <button class="link-btn danger" @click="removeFootprint(item)"><el-icon><Delete /></el-icon>删除</button>
                </div>
              </li>
            </ul>
          </template>
        </section>
      </div>
    </div>

    <el-dialog v-model="addressVisible" :title="editingId ? '编辑收货地址' : '新增收货地址'" width="520px">
      <div class="address-form">
        <div class="form-row">
          <label class="field"><span>收货人</span><el-input v-model="addressForm.receiver" maxlength="32" /></label>
          <label class="field"><span>手机号</span><el-input v-model="addressForm.phone" maxlength="20" /></label>
        </div>
        <div class="form-row three">
          <label class="field"><span>省份</span><el-input v-model="addressForm.province" maxlength="32" /></label>
          <label class="field"><span>城市</span><el-input v-model="addressForm.city" maxlength="32" /></label>
          <label class="field"><span>区县</span><el-input v-model="addressForm.district" maxlength="32" /></label>
        </div>
        <label class="field"><span>详细地址</span><el-input v-model="addressForm.detail" maxlength="128" /></label>
        <label class="switch">
          <el-switch v-model="addressForm.isDefault" :active-value="1" :inactive-value="0" />
          <span>设为默认收货地址</span>
        </label>
      </div>
      <template #footer>
        <button class="m-btn" @click="addressVisible = false">取消</button>
        <button class="m-btn m-btn--primary" @click="saveAddress">保存</button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.profile-page { padding: 20px 0 60px; }
.page-head { display: flex; align-items: baseline; gap: 12px; margin-bottom: 16px; }
.page-head h1 { font-size: 24px; font-weight: 700; }
.head-note { color: var(--ink-4); font-size: 12px; }

.profile-layout { display: grid; grid-template-columns: 250px 1fr; gap: 16px; align-items: start; }

.account-card { display: flex; flex-direction: column; align-items: center; padding: 26px 18px 0; border: 1px solid var(--line); border-radius: var(--radius-l); background: var(--surface); }
.avatar { display: grid; place-items: center; width: 64px; height: 64px; border-radius: 50%; background: var(--brand); color: #fff; font-size: 26px; font-weight: 600; }
.account-name { margin: 12px 0 8px; font-size: 16px; font-weight: 600; }
.account-id { margin-top: 8px; color: var(--ink-4); font-size: 11px; }
.account-nav { width: 100%; margin-top: 20px; border-top: 1px solid var(--line); padding-top: 10px; }
.account-nav button { display: block; width: 100%; padding: 10px 12px; border: 0; border-radius: var(--radius-m); background: none; color: var(--ink-2); font-size: 13px; text-align: left; cursor: pointer; }
.account-nav button:hover { background: var(--surface-2); color: var(--brand); }
.account-nav button.active { background: var(--brand-soft); color: var(--brand); font-weight: 600; }
.account-foot { width: calc(100% + 36px); margin: 16px -18px 0; padding: 14px 18px; border-top: 1px solid var(--line); background: var(--surface-2); border-radius: 0 0 var(--radius-l) var(--radius-l); }
.account-foot b { display: block; color: var(--brand); font-size: 20px; font-weight: 700; }
.account-foot small { color: var(--ink-4); font-size: 11px; }
.shop-state { margin: 0 0 12px; font-size: 13px; color: var(--ink-2); }
.shop-state.warn { color: var(--warn); }
.account-foot--plain { margin-top: 10px; border-radius: 0 0 var(--radius-l) var(--radius-l); }

/* 积分与消息 */
.points-row { display: grid; grid-template-columns: minmax(0, 220px) minmax(0, 1fr); gap: 20px; align-items: start; }
.points-card { padding: 16px; border: 1px solid var(--line); border-radius: var(--radius-l); background: var(--surface-2); }
.points-card span { color: var(--ink-3); font-size: 12px; }
.points-card b { display: block; margin: 4px 0 2px; color: var(--brand); font-size: 28px; font-weight: 700; font-variant-numeric: tabular-nums; }
.points-card small { color: var(--ink-4); font-size: 11px; }
.points-ledger { display: grid; gap: 6px; max-height: 132px; overflow: auto; }
.points-ledger li { display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 7px 10px; border-radius: 8px; background: var(--surface-2); font-size: 12px; color: var(--ink-2); }
.points-ledger em { color: var(--ink-3); font-style: normal; font-variant-numeric: tabular-nums; }
.points-ledger em.plus { color: var(--brand); font-weight: 600; }
.notice-list { border-top: 1px solid var(--line); }
.notice-list li { display: grid; grid-template-columns: 68px minmax(0, 1fr) auto; align-items: center; gap: 10px; padding: 11px 20px; border-bottom: 1px solid var(--line); font-size: 12px; color: var(--ink-2); cursor: pointer; }
.notice-list li.unread { background: var(--brand-soft); }
.notice-list li.unread .notice-text { font-weight: 600; }
.notice-list .notice-text { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.notice-list small { color: var(--ink-4); }
.points-ledger .muted, .notice-list .muted { color: var(--ink-4); cursor: default; background: none; }
.notice-list .muted { display: block; text-align: center; padding: 18px; }

.profile-main { display: flex; flex-direction: column; gap: 16px; }
.block { overflow: hidden; }
.panel-hint { color: var(--ink-4); font-size: 12px; }
.block-body { padding: 20px; }
.form-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 16px; }
.field { display: flex; flex-direction: column; gap: 6px; }
.field > span { color: var(--ink-3); font-size: 12px; }
.block-foot { padding: 0 20px 20px; }

.address-list { padding: 6px 20px 20px; }
.address-item { padding: 16px 0; border-bottom: 1px solid var(--line); }
.address-item:last-child { border-bottom: 0; }
.addr-head { display: flex; align-items: center; gap: 10px; }
.addr-head b { font-size: 14px; }
.addr-phone { color: var(--ink-3); font-size: 13px; }
.addr-detail { margin-top: 6px; color: var(--ink-2); font-size: 13px; line-height: 1.6; }
.addr-actions { display: flex; gap: 14px; margin-top: 10px; }
.link-btn { display: inline-flex; align-items: center; gap: 4px; border: 0; background: none; color: var(--ink-3); font-size: 12px; cursor: pointer; }
.link-btn:hover { color: var(--brand); }
.link-btn.danger:hover { color: var(--brand); }
.m-empty.small { padding: 40px 0; }

.head-tools { display: flex; align-items: center; gap: 16px; }
.switch-inline { display: inline-flex; align-items: center; gap: 6px; color: var(--ink-3); font-size: 12px; }
.interest-note { padding: 0 20px 4px; color: var(--ink-4); font-size: 12px; }
.interest-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(160px, 1fr)); gap: 14px; padding: 16px 20px 20px; }
.interest-card { border: 1px solid var(--line); border-radius: var(--radius-m); overflow: hidden; background: var(--surface); }
.interest-thumb { width: 100%; aspect-ratio: 1 / 1; object-fit: cover; cursor: pointer; background: var(--surface-2); }
.interest-body { display: flex; flex-direction: column; align-items: flex-start; gap: 4px; padding: 10px 12px 12px; }
.interest-name { display: block; max-width: 100%; overflow: hidden; color: var(--ink-1); font-size: 13px; font-weight: 600; text-overflow: ellipsis; white-space: nowrap; cursor: pointer; }
.interest-name:hover { color: var(--brand); }
.interest-price { color: var(--brand); font-size: 14px; font-weight: 700; }
.interest-meta { color: var(--ink-4); font-size: 11px; }
.interest-body .link-btn { margin-top: 2px; }

.address-form { display: flex; flex-direction: column; gap: 14px; }
.form-row { display: grid; grid-template-columns: 1fr 1fr; gap: 14px; }
.form-row.three { grid-template-columns: repeat(3, 1fr); }
.switch { display: flex; align-items: center; gap: 8px; color: var(--ink-2); font-size: 13px; }

@media (max-width: 900px) {
  .profile-layout { grid-template-columns: 1fr; }
  .account-card { align-items: flex-start; padding: 20px; }
  .avatar { width: 48px; height: 48px; font-size: 20px; }
  .account-nav { display: flex; flex-wrap: wrap; gap: 6px; }
  .account-nav button { width: auto; }
  .account-foot { width: calc(100% + 40px); margin: 14px -20px 0; }
  .form-grid, .form-row, .form-row.three { grid-template-columns: 1fr; }
}
</style>
