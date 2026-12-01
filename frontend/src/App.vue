<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ArrowRight, ChatDotRound, Close, Goods, Headset, Search, Service, Shop, ShoppingCart, User, Van } from '@element-plus/icons-vue'
import http from './api/http'
import BrandLogo from './components/BrandLogo.vue'

const route = useRoute()
const router = useRouter()

const search = ref(typeof route.query.q === 'string' ? route.query.q : '')
const token = ref(localStorage.getItem('mall_token'))
const currentRole = ref(localStorage.getItem('mall_role'))
const cartCount = ref(0)

const hotWords = ['降噪耳机', '智能手环', '氛围灯', '双肩包', '咖啡机']

const isAuthPage = computed(() => route.name === 'login')
/* 控制台类页面属于高密度表格，悬浮球会遮挡操作列，因此在这些页面隐藏 */
const hideAssistant = computed(() => route.name === 'workspace')

/* ---------------- AI 导购 ---------------- */
const aiOpen = ref(false)
const aiInput = ref('')
type AiCheckoutLine = { productId: number; productName: string; quantity: number; price: number; amount: number }
type AiCheckout = {
  items: AiCheckoutLine[]; addressId: number; receiver: string; phone: string; addressText: string
  originalAmount: number; discountAmount: number; payableAmount: number; couponName?: string; payNow: boolean; payHint: string
}
type AiAction = {
  token: string; type: string; productId: number; productName: string; quantity: number; amount: number
  hint: string; checkout?: AiCheckout
}
type AiStep = { tool: string; args: string; result: string; millis: number; ok: boolean }
type AiCitation = { articleId: number; title: string; snippet: string; score: number; updatedAt: string }
/* 多 Agent 协作轨迹：固定四段，skipped 表示本次未参与 */
type AiStage = { name: string; label: string; summary: string; millis: number; source: string; skipped: boolean }
type AiMessage = {
  role: 'assistant' | 'user'; text: string; intent?: string; productIds?: number[]
  action?: AiAction; actionState?: 'pending' | 'done' | 'cancelled' | 'failed'; trace?: AiStep[]
  citations?: AiCitation[]; orderNo?: string; orderPaid?: boolean; stages?: AiStage[]
  modelRejected?: boolean; unverifiedClaims?: string[]
}
const aiMessages = ref<AiMessage[]>([{ role: 'assistant', text: '你好，我是智能商城 Agent。可以帮你按预算选品、对比参数，也能直接帮你下单：说“把降噪耳机下单”或“结算购物车”，我会先生成订单草稿，你确认后才创建。' }])
const aiLoading = ref(false)
let conversationId = sessionStorage.getItem('mall_ai_conversation') || crypto.randomUUID()
sessionStorage.setItem('mall_ai_conversation', conversationId)
function resetConversation() {
  conversationId = crypto.randomUUID()
  sessionStorage.setItem('mall_ai_conversation', conversationId)
}
const quickPrompts = ['500 元以内通勤好物', '帮我对比适合通勤的商品', '结算购物车里的商品', '查询我的订单状态', '查看售后进度']
const intentLabel: Record<string, string> = { SHOPPING_GUIDE: '智能导购', PRODUCT_COMPARE: '商品对比', PERSONAL_RECOMMENDATION: '个性推荐', ORDER_SERVICE: '订单客服', AFTER_SALE: '售后客服', CHECKOUT: '一键下单' }

watch(() => route.path, () => {
  token.value = localStorage.getItem('mall_token')
  currentRole.value = localStorage.getItem('mall_role')
  // 同一标签页换账号后沿用旧会话号会被服务端判定为越权，这里按登录态重置
  if (localStorage.getItem('mall_token') !== sessionStorage.getItem('mall_ai_owner')) {
    sessionStorage.setItem('mall_ai_owner', localStorage.getItem('mall_token') || '')
    resetConversation()
  }
  syncCart()
})

/** 判断是否值得走自然语言解析：短词按普通搜索，长句/带预算或排序意图才调 AI 解析 */
const NL_HINTS = /(以内|以下|以上|左右|预算|\d+\s*(元|块)|便宜|实惠|贵|高端|销量|热销|热门|最新|适合|通勤|帮我|找个|推荐)/
function looksNatural(text: string) { return text.length >= 8 || NL_HINTS.test(text) }
function submitSearch() {
  const keyword = search.value.trim()
  const natural = !!keyword && looksNatural(keyword)
  router.push({ path: '/', query: keyword ? { q: keyword, ...(natural ? { nl: '1' } : {}) } : {} })
  if (route.name === 'home') window.setTimeout(() => document.querySelector('.product-floor')?.scrollIntoView({ behavior: 'smooth' }), 60)
}
function searchWord(word: string) { search.value = word; submitSearch() }
function goToAnchor(anchor: string) {
  if (route.name === 'home') document.querySelector(anchor)?.scrollIntoView({ behavior: 'smooth' })
  else router.push({ name: 'home', hash: anchor })
}
function goToCart() { router.push({ name: 'cart' }) }
function logout() {
  localStorage.removeItem('mall_token'); localStorage.removeItem('mall_role')
  token.value = null; currentRole.value = null; cartCount.value = 0
  ElMessage.success('已退出登录'); router.push('/login')
}
async function syncCart() {
  if (!localStorage.getItem('mall_token')) { cartCount.value = 0; return }
  try {
    const response = await http.get('/cart')
    const items = response.data?.data || []
    cartCount.value = items.reduce((sum: number, item: any) => sum + (item.quantity || 0), 0)
  } catch { cartCount.value = 0 }
}
async function askAi() {
  const message = aiInput.value.trim()
  if (!message || aiLoading.value) return
  if (!token.value) { ElMessage.info('登录后即可使用 AI 导购'); router.push('/login'); return }
  aiMessages.value.push({ role: 'user', text: message }); aiInput.value = ''; aiLoading.value = true
  try {
    const response = await http.post('/ai/chat', { conversationId, message })
    const data = response.data?.data
    aiMessages.value.push({
      role: 'assistant', text: data?.reply || '我正在整理推荐，请稍后再试。', intent: data?.intent,
      productIds: data?.suggestedProductIds || [], trace: data?.toolTrace || [],
      citations: data?.citations || [], stages: data?.stages || [],
      modelRejected: data?.modelRejected === true,
      unverifiedClaims: data?.unverifiedClaims || [],
      action: data?.pendingAction || undefined, actionState: data?.pendingAction ? 'pending' : undefined
    })
  } catch (error: any) {
    const reason = error?.message || '暂时无法连接 AI 服务。'
    // 会话号被别的账号占用时换一个，否则后续每轮都会被拒绝
    if (String(reason).includes('会话不属于当前用户')) resetConversation()
    aiMessages.value.push({ role: 'assistant', text: reason })
  } finally {
    aiLoading.value = false; await nextTick()
    document.querySelector('.ai-messages')?.scrollTo({ top: 99999, behavior: 'smooth' })
  }
}
function askPrompt(prompt: string) { aiInput.value = prompt; askAi() }

/* Agent 生成的写操作只是草稿，必须用户点确认才落库；加购与下单走不同的确认接口 */
async function confirmAction(message: AiMessage, payNow = false) {
  const action = message.action
  if (!action || message.actionState !== 'pending') return
  if (action.type === 'PLACE_ORDER') { await confirmOrder(message, payNow); return }
  try {
    const response = await http.post(`/ai/actions/${action.token}/confirm`)
    const data = response.data?.data
    message.actionState = 'done'
    aiMessages.value.push({ role: 'assistant', text: `已加入购物车：${data?.productName || action.productName} × ${data?.quantity || action.quantity}。` })
    await syncCart()
  } catch (error: any) {
    message.actionState = 'failed'
    ElMessage.error(error.message || '确认失败，请重新发起')
  }
}
async function confirmOrder(message: AiMessage, payNow: boolean) {
  const action = message.action
  if (!action) return
  try {
    const response = await http.post(`/ai/orders/${action.token}/confirm`, null, { params: { payNow } })
    const data = response.data?.data
    message.actionState = 'done'
    message.orderNo = data?.orderNo
    message.orderPaid = !!data?.paid
    const amount = data?.totalAmount ?? action.checkout?.payableAmount ?? action.amount
    aiMessages.value.push({
      role: 'assistant',
      text: `${data?.message || '订单已创建'}。订单号 ${data?.orderNo}，应付 ¥${amount}。`,
      orderNo: data?.orderNo, orderPaid: !!data?.paid
    })
    if (data?.paid) ElMessage.success('下单并支付成功')
    else ElMessage.success('订单已创建，请到订单页完成支付')
    await syncCart()
  } catch (error: any) {
    message.actionState = 'failed'
    ElMessage.error(error.message || '下单失败，请重新发起')
  }
}
async function cancelAction(message: AiMessage) {
  if (!message.action || message.actionState !== 'pending') return
  const path = message.action.type === 'PLACE_ORDER' ? 'orders' : 'actions'
  try { await http.delete(`/ai/${path}/${message.action.token}`) } catch { /* 过期也视为已取消 */ }
  message.actionState = 'cancelled'
}
function openOrders() { aiOpen.value = false; router.push('/orders') }

const actionStateText: Record<string, string> = { done: '已执行', cancelled: '已取消', failed: '执行失败，请重新发起' }
function formatMillis(ms: number) {
  if (!ms) return '0ms'
  return ms >= 1000 ? `${(ms / 1000).toFixed(1)}s` : `${ms}ms`
}
function openSuggestedProduct(id: number) { aiOpen.value = false; router.push(`/products/${id}`) }

/* 页面内的 AI 入口（首页专区、商品详情）通过事件唤起面板，避免跨层 props */
function handleOpenAi(event: Event) {
  const detail = (event as CustomEvent<{ prompt?: string }>).detail || {}
  aiOpen.value = true
  if (!detail.prompt) return
  if (!token.value) { ElMessage.info('登录后即可使用 AI 导购'); return }
  aiInput.value = detail.prompt
  askAi()
}

onMounted(() => { syncCart(); window.addEventListener('mall:open-ai', handleOpenAi) })
onUnmounted(() => window.removeEventListener('mall:open-ai', handleOpenAi))
</script>

<template>
  <!-- 登录页独立布局 -->
  <div v-if="isAuthPage" class="auth-page"><router-view /></div>

  <div v-else class="app-frame">
    <!-- 顶部工具条 -->
    <div class="topbar">
      <div class="shell topbar-inner">
        <span class="welcome">欢迎来到智能商城 · 全场包邮 · 7 天无理由退换</span>
        <nav class="topbar-nav">
          <router-link v-if="token" to="/orders">我的订单</router-link>
          <router-link v-if="token" to="/profile">个人中心</router-link>
          <router-link v-if="['ADMIN', 'SELLER'].includes(currentRole || '')" to="/workspace">商家工作台</router-link>
          <a href="#promise" @click.prevent="goToAnchor('#promise')">客户服务</a>
          <span class="divider"></span>
          <template v-if="token">
            <el-dropdown trigger="click">
              <button class="account-link">
                <el-icon><User /></el-icon>
                {{ currentRole === 'SELLER' ? '商家账户' : currentRole === 'ADMIN' ? '管理员' : '我的账户' }}
              </button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item @click="router.push({ name: 'profile' })">个人中心</el-dropdown-item>
                  <el-dropdown-item v-if="['ADMIN', 'SELLER'].includes(currentRole || '')" @click="router.push({ name: 'workspace' })">工作台</el-dropdown-item>
                  <el-dropdown-item divided @click="logout">退出登录</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </template>
          <router-link v-else to="/login" class="login-link">登录 / 注册</router-link>
        </nav>
      </div>
    </div>

    <!-- 主搜索区 -->
    <header class="masthead">
      <div class="shell masthead-inner">
        <router-link to="/" class="brand">
          <BrandLogo :size="44" variant="tile" />
          <span class="brand-text">
            <b>智能商城</b>
            <small>LLM AGENT MALL</small>
          </span>
        </router-link>

        <div class="search-block">
          <div class="search-bar">
            <button class="search-scope">商品<el-icon><ArrowRight /></el-icon></button>
            <input v-model="search" placeholder="搜索商品，也可直接说：500 以内的降噪耳机，要销量高的" @keyup.enter="submitSearch" />
            <button class="search-submit" @click="submitSearch"><el-icon><Search /></el-icon>搜索</button>
          </div>
          <div class="hot-words">
            <span>热搜</span>
            <button v-for="word in hotWords" :key="word" @click="searchWord(word)">{{ word }}</button>
          </div>
        </div>

        <div class="masthead-actions">
          <button class="cart-entry" @click="goToCart">
            <el-icon><ShoppingCart /></el-icon>
            <span>购物车</span>
            <em v-if="cartCount">{{ cartCount > 99 ? '99+' : cartCount }}</em>
          </button>
          <router-link v-if="!token" to="/login" class="m-btn m-btn--primary m-btn--sm">登录 / 注册</router-link>
        </div>
      </div>
    </header>

    <!-- 分类导航 -->
    <nav class="navbar">
      <div class="shell navbar-inner">
        <div class="all-categories">
          <el-icon><Shop /></el-icon>全部商品分类
          <span class="caret">▾</span>
        </div>
        <div class="nav-links">
          <router-link :to="{ name: 'home' }">首页</router-link>
          <router-link :to="{ name: 'coupons' }">领券中心</router-link>
          <a href="#flash" @click.prevent="goToAnchor('#flash')">限时好价</a>
          <a href="#ai-guide" @click.prevent="goToAnchor('#ai-guide')">AI 智能导购</a>
          <a href="#recommend" @click.prevent="goToAnchor('#recommend')">为你推荐</a>
          <a href="#promise" @click.prevent="goToAnchor('#promise')">服务保障</a>
        </div>
        <span class="nav-note">AI 导购已服务 12,800+ 用户</span>
      </div>
    </nav>

    <main class="app-main">
      <router-view />
    </main>

    <!-- 页脚 -->
    <footer class="site-footer">
      <section id="promise" class="m-promise shell">
        <div><span class="ico"><el-icon><Goods /></el-icon></span><span><b>正品保障</b><small>所有商品平台严选</small></span></div>
        <div><span class="ico"><el-icon><Van /></el-icon></span><span><b>极速发货</b><small>48 小时内出库</small></span></div>
        <div><span class="ico"><el-icon><Service /></el-icon></span><span><b>7 天无理由</b><small>不满意可退换</small></span></div>
        <div><span class="ico"><el-icon><Headset /></el-icon></span><span><b>Agent 专属客服</b><small>订单售后全程陪伴</small></span></div>
      </section>

      <div class="shell footer-grid">
        <div class="footer-brand">
          <div class="footer-logo"><BrandLogo :size="30" variant="tile" /><b>智能商城</b></div>
          <p>基于大语言模型 Agent 的智能商城设计与实现</p>
          <div class="footer-badges"><span>Agent 导购</span><span>秒级响应</span><span>安全支付</span></div>
        </div>
        <div class="footer-col">
          <h4>购物指南</h4>
          <a href="#promise" @click.prevent="goToAnchor('#promise')">服务保障</a>
          <a href="#promise" @click.prevent="goToAnchor('#promise')">配送说明</a>
          <a href="#promise" @click.prevent="goToAnchor('#promise')">支付方式</a>
        </div>
        <div class="footer-col">
          <h4>商家服务</h4>
          <router-link to="/workspace">商家工作台</router-link>
          <router-link to="/workspace">商品发布</router-link>
          <router-link to="/workspace">售后处理</router-link>
        </div>
        <div class="footer-col">
          <h4>关于我们</h4>
          <a href="#ai-guide" @click.prevent="goToAnchor('#ai-guide')">AI 能力</a>
          <a href="#promise" @click.prevent="goToAnchor('#promise')">联系我们</a>
          <span class="footer-version">v1.0 · 毕业设计演示环境</span>
        </div>
      </div>
      <div class="footer-bottom"><div class="shell">© 2026 基于大语言模型 Agent 的智能商城设计与实现 · 本站为教学演示项目，支付与物流均为模拟流程</div></div>
    </footer>

    <!-- AI 导购悬浮入口（控制台页面隐藏） -->
    <button v-if="!hideAssistant" class="ai-fab" :class="{ active: aiOpen }" @click="aiOpen = !aiOpen">
      <el-icon><ChatDotRound /></el-icon>
      <span>AI 导购</span>
    </button>

    <transition name="panel">
      <aside v-if="aiOpen && !hideAssistant" class="ai-panel">
        <header class="ai-head">
          <div class="ai-identity">
            <span class="ai-orb">AI</span>
            <div>
              <b>智能商城 Agent</b>
              <small>导购 · 对比 · 订单 · 售后</small>
            </div>
          </div>
          <button class="ai-close" @click="aiOpen = false"><el-icon><Close /></el-icon></button>
        </header>

        <div class="ai-quick">
          <button v-for="prompt in quickPrompts" :key="prompt" @click="askPrompt(prompt)">{{ prompt }}</button>
        </div>

        <div class="ai-messages">
          <div v-for="(message, index) in aiMessages" :key="index" :class="['ai-message', message.role]">
            <small v-if="message.intent" class="intent">{{ intentLabel[message.intent] || message.intent }}</small>
            <span>{{ message.text }}</span>
            <small v-if="message.modelRejected" class="ai-flag">
              模型回答未通过事实校验，已改用规则回答
            </small>
            <small v-else-if="message.unverifiedClaims?.length" class="ai-flag">
              含主观判断（{{ message.unverifiedClaims.join('、') }}），参数请以上方规格表为准
            </small>
            <div v-if="message.stages?.length" class="ai-stages">
              <span v-for="stage in message.stages" :key="stage.name"
                    :class="['ai-stage', { off: stage.skipped, model: stage.source === 'MODEL' }]"
                    :title="stage.summary">
                {{ stage.label }}<em>{{ stage.skipped ? '跳过' : formatMillis(stage.millis) }}</em>
              </span>
            </div>
            <div v-if="message.action" class="ai-action">
              <!-- 下单草稿：地址、商品行、优惠、应付一次性摊开，确认按钮即完成下单 -->
              <template v-if="message.action.type === 'PLACE_ORDER' && message.action.checkout">
                <div class="ai-action-head">
                  <span>待确认订单</span>
                  <b>{{ message.action.checkout.items.length }} 种商品</b>
                  <em>¥{{ message.action.checkout.payableAmount }}</em>
                </div>
                <ul class="ai-order-lines">
                  <li v-for="line in message.action.checkout.items" :key="line.productId">
                    <span>{{ line.productName }} × {{ line.quantity }}</span>
                    <em>¥{{ line.amount }}</em>
                  </li>
                </ul>
                <div class="ai-order-addr">
                  <b>{{ message.action.checkout.receiver }}</b>
                  <span>{{ message.action.checkout.phone }}</span>
                  <small>{{ message.action.checkout.addressText }}</small>
                </div>
                <div class="ai-order-sum">
                  <span>商品合计 ¥{{ message.action.checkout.originalAmount }}</span>
                  <span v-if="Number(message.action.checkout.discountAmount) > 0">
                    {{ message.action.checkout.couponName || '优惠券' }} −¥{{ message.action.checkout.discountAmount }}
                  </span>
                  <b>应付 ¥{{ message.action.checkout.payableAmount }}</b>
                </div>
                <p>{{ message.action.checkout.payHint }}</p>
                <div v-if="message.actionState === 'pending'" class="ai-action-btns order">
                  <!-- 用户说过“一起付款”时把支付放在主位，但两个按钮语义始终分离：点哪个才执行哪个 -->
                  <template v-if="message.action.checkout.payNow">
                    <button class="ok pay" @click="confirmAction(message, true)">下单并支付</button>
                    <button class="ok" @click="confirmAction(message, false)">仅下单</button>
                  </template>
                  <template v-else>
                    <button class="ok" @click="confirmAction(message, false)">确认下单</button>
                    <button class="ok pay" @click="confirmAction(message, true)">下单并支付</button>
                  </template>
                  <button class="ghost" @click="cancelAction(message)">取消</button>
                </div>
                <small v-else>{{ actionStateText[message.actionState || ''] }}</small>
              </template>
              <template v-else>
                <div class="ai-action-head">
                  <span>待确认操作</span>
                  <b>{{ message.action.productName }} × {{ message.action.quantity }}</b>
                  <em>¥{{ message.action.amount }}</em>
                </div>
                <p>{{ message.action.hint }}</p>
                <div v-if="message.actionState === 'pending'" class="ai-action-btns">
                  <button class="ok" @click="confirmAction(message)">确认加入购物车</button>
                  <button class="ghost" @click="cancelAction(message)">取消</button>
                </div>
                <small v-else>{{ actionStateText[message.actionState || ''] }}</small>
              </template>
            </div>
            <button v-if="message.orderNo" class="ai-order-link" @click="openOrders">
              查看订单 {{ message.orderNo }} · {{ message.orderPaid ? '已支付' : '待支付' }}<el-icon><ArrowRight /></el-icon>
            </button>
            <details v-if="message.citations?.length" class="ai-cites">
              <summary>依据 {{ message.citations.length }} 条平台规则</summary>
              <ul>
                <li v-for="cite in message.citations" :key="cite.articleId">
                  <div class="cite-head"><b>{{ cite.title }}</b><small>{{ cite.updatedAt }}</small></div>
                  <p>{{ cite.snippet }}</p>
                </li>
              </ul>
            </details>
            <div v-if="message.trace?.length" class="ai-trace">
              <span v-for="(step, i) in message.trace" :key="i" :class="{ bad: !step.ok }" :title="step.args + ' → ' + step.result">
                {{ step.tool }} · {{ step.millis }}ms
              </span>
            </div>
            <div v-if="message.productIds?.length" class="suggested">
              <button v-for="id in message.productIds" :key="id" @click="openSuggestedProduct(id)">
                查看商品 #{{ id }}<el-icon><ArrowRight /></el-icon>
              </button>
            </div>
          </div>
          <div v-if="aiLoading" class="ai-message assistant typing"><i></i><i></i><i></i> 正在调用商城数据</div>
        </div>

        <div class="ai-input">
          <input v-model="aiInput" maxlength="1000" placeholder="说出预算、场景，或查询订单售后" @keyup.enter="askAi" />
          <button :disabled="aiLoading" @click="askAi">发送</button>
        </div>
        <p class="ai-disclaimer">AI 生成的推荐仅供参考，下单前请核对商品参数</p>
      </aside>
    </transition>
  </div>
</template>

<style scoped>
.app-frame { min-height: 100vh; display: flex; flex-direction: column; background: var(--bg); }
.app-main { flex: 1; }

/* ---------- 顶部工具条 ---------- */
.topbar { background: #f7f7f8; border-bottom: 1px solid var(--line); color: var(--ink-3); font-size: 12px; }
.topbar-inner { display: flex; align-items: center; justify-content: space-between; height: 34px; }
.welcome { color: var(--ink-3); }
.topbar-nav { display: flex; align-items: center; gap: 16px; }
.topbar-nav a:hover { color: var(--brand); }
.topbar-nav .divider { width: 1px; height: 12px; background: var(--line-strong); }
.account-link, .login-link { display: inline-flex; align-items: center; gap: 4px; border: 0; background: none; color: var(--ink-2); font-size: 12px; cursor: pointer; }
.account-link:hover, .login-link:hover { color: var(--brand); }
.login-link { color: var(--brand); font-weight: 600; }

/* ---------- 主搜索区 ---------- */
.masthead { background: var(--surface); }
.masthead-inner { display: flex; align-items: center; gap: 32px; padding: 20px 0 16px; }
.brand { display: flex; align-items: center; gap: 10px; flex: none; }
.brand .brand-logo { filter: drop-shadow(0 4px 10px rgba(217, 43, 43, .2)); }
.brand-text b { display: block; font-size: 20px; font-weight: 700; letter-spacing: .01em; }
.brand-text small { display: block; margin-top: 1px; color: var(--ink-4); font-size: 9px; letter-spacing: .16em; }

.search-block { flex: 1; max-width: 620px; }
.search-bar { display: flex; align-items: stretch; height: 42px; border: 2px solid var(--brand); border-radius: var(--radius-m); overflow: hidden; background: var(--surface); }
.search-scope { display: flex; align-items: center; gap: 4px; padding: 0 10px 0 14px; border: 0; border-right: 1px solid var(--line); background: var(--surface-2); color: var(--ink-2); font-size: 13px; cursor: pointer; }
.search-scope .el-icon { font-size: 10px; transform: rotate(90deg); color: var(--ink-4); }
.search-bar input { flex: 1; min-width: 0; padding: 0 14px; border: 0; outline: 0; background: transparent; font-size: 14px; }
.search-bar input::placeholder { color: var(--ink-4); }
.search-submit { display: flex; align-items: center; gap: 5px; width: 96px; justify-content: center; border: 0; background: var(--brand); color: #fff; font-size: 15px; font-weight: 600; cursor: pointer; }
.search-submit:hover { background: var(--brand-dark); }
.hot-words { display: flex; align-items: center; gap: 12px; margin-top: 9px; color: var(--ink-4); font-size: 12px; overflow: hidden; }
.hot-words button { border: 0; background: none; color: var(--ink-3); font-size: 12px; cursor: pointer; padding: 0; white-space: nowrap; }
.hot-words button:hover { color: var(--brand); }

.masthead-actions { display: flex; align-items: center; gap: 14px; flex: none; }
.cart-entry {
  position: relative; display: flex; align-items: center; gap: 7px; height: 42px; padding: 0 18px;
  border: 1px solid var(--line-strong); border-radius: var(--radius-m); background: var(--surface);
  color: var(--ink-2); font-size: 14px; cursor: pointer;
}
.cart-entry:hover { border-color: var(--brand); color: var(--brand); }
.cart-entry em {
  position: absolute; top: -7px; right: -7px; min-width: 18px; height: 18px; padding: 0 5px;
  border-radius: 9px; background: var(--brand); color: #fff; font-size: 11px; font-style: normal;
  line-height: 18px; text-align: center; font-weight: 600;
}

/* ---------- 分类导航 ---------- */
.navbar { background: var(--surface); border-top: 1px solid var(--line); border-bottom: 1px solid var(--line); }
.navbar-inner { display: flex; align-items: center; height: 44px; gap: 6px; }
.all-categories {
  display: flex; align-items: center; gap: 8px; width: 220px; height: 44px; padding: 0 16px;
  background: var(--brand); color: #fff; font-size: 15px; font-weight: 600;
}
.all-categories .caret { margin-left: auto; font-size: 11px; opacity: .8; }
.nav-links { display: flex; align-items: center; gap: 26px; padding-left: 22px; }
.nav-links a { font-size: 14px; font-weight: 500; color: var(--ink-2); white-space: nowrap; }
.nav-links a:hover, .nav-links a.router-link-active { color: var(--brand); }
.nav-note { margin-left: auto; color: var(--ink-4); font-size: 12px; }

/* ---------- 页脚 ---------- */
.site-footer { margin-top: 48px; background: var(--surface); }
.footer-grid { display: grid; grid-template-columns: 1.6fr 1fr 1fr 1fr; gap: 32px; padding: 36px 0 30px; }
.footer-logo { display: flex; align-items: center; gap: 9px; }
.footer-logo b { font-size: 17px; }
.footer-brand p { margin-top: 12px; color: var(--ink-3); font-size: 12px; line-height: 1.7; }
.footer-badges { display: flex; gap: 8px; margin-top: 14px; }
.footer-badges span { padding: 3px 8px; border: 1px solid var(--line); border-radius: var(--radius-xs); color: var(--ink-3); font-size: 11px; }
.footer-col h4 { margin: 0 0 12px; font-size: 14px; font-weight: 600; }
.footer-col a, .footer-col span { display: block; margin-bottom: 9px; color: var(--ink-3); font-size: 12px; }
.footer-col a:hover { color: var(--brand); }
.footer-version { color: var(--ink-4) !important; }
.footer-bottom { border-top: 1px solid var(--line); padding: 16px 0; color: var(--ink-4); font-size: 12px; text-align: center; background: var(--surface-2); }

/* ---------- AI 导购 ---------- */
.ai-fab {
  position: fixed; right: 26px; bottom: 26px; z-index: 30;
  display: flex; align-items: center; gap: 8px; height: 46px; padding: 0 18px;
  border: 0; border-radius: var(--radius-pill); background: var(--ai); color: #fff;
  font-size: 14px; font-weight: 600; cursor: pointer; box-shadow: 0 8px 22px rgba(75, 90, 228, .32);
  transition: transform .18s, background .18s;
}
.ai-fab:hover { transform: translateY(-2px); background: var(--ai-dark); }
.ai-fab.active { background: var(--ink); box-shadow: var(--shadow-l); }

.ai-panel {
  position: fixed; right: 26px; bottom: 84px; z-index: 29;
  display: flex; flex-direction: column; width: 400px; height: 600px; max-height: calc(100vh - 130px);
  border: 1px solid var(--line); border-radius: var(--radius-l); background: var(--surface);
  box-shadow: var(--shadow-l); overflow: hidden;
}
.ai-head { display: flex; align-items: center; justify-content: space-between; padding: 16px 18px; border-bottom: 1px solid var(--line); background: linear-gradient(120deg, #f7f8ff, #fff); }
.ai-identity { display: flex; align-items: center; gap: 10px; }
.ai-orb { display: grid; place-items: center; width: 34px; height: 34px; border-radius: 10px; background: var(--ai); color: #fff; font-size: 13px; font-weight: 700; }
.ai-identity b { display: block; font-size: 14px; }
.ai-identity small { color: var(--ink-4); font-size: 11px; }
.ai-close { display: grid; place-items: center; width: 28px; height: 28px; border: 0; border-radius: var(--radius-s); background: transparent; color: var(--ink-3); cursor: pointer; }
.ai-close:hover { background: var(--surface-2); color: var(--ink); }
.ai-quick { display: flex; gap: 6px; padding: 10px 14px; overflow-x: auto; border-bottom: 1px solid var(--line); }
.ai-quick button { flex: none; padding: 5px 9px; border: 1px solid #dfe2fb; border-radius: var(--radius-pill); background: var(--ai-soft); color: var(--ai); font-size: 11px; cursor: pointer; }
.ai-quick button:hover { background: #e4e7fd; }
.ai-messages { flex: 1; padding: 16px 14px; overflow-y: auto; background: var(--surface-2); }
.ai-message { width: fit-content; max-width: 88%; margin-bottom: 12px; padding: 10px 12px; border-radius: 10px 10px 10px 3px; background: var(--surface); box-shadow: var(--shadow-s); color: var(--ink-2); font-size: 13px; line-height: 1.65; white-space: pre-wrap; }
.ai-message.user { margin-left: auto; background: var(--ai); color: #fff; border-radius: 10px 10px 3px 10px; white-space: normal; }
.ai-flag { display: block; margin-top: 6px; color: var(--warn); font-size: 11px; }
.intent { display: inline-block; margin-bottom: 6px; padding: 2px 6px; border-radius: var(--radius-xs); background: var(--ai-soft); color: var(--ai); font-size: 10px; }
.suggested { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 9px; }
.suggested button { display: inline-flex; align-items: center; gap: 3px; padding: 4px 8px; border: 1px solid #dfe2fb; border-radius: var(--radius-s); background: var(--surface); color: var(--ai); font-size: 11px; cursor: pointer; }
.suggested button:hover { border-color: var(--ai); }
.ai-action { margin-top: 10px; padding: 10px; border: 1px solid #dfe2fb; border-radius: var(--radius-s); background: #f7f8ff; }
.ai-action-head { display: flex; align-items: center; gap: 8px; font-size: 12px; color: var(--ink-3); }
.ai-action-head b { color: var(--ink); font-size: 12px; }
.ai-action-head em { margin-left: auto; font-style: normal; font-weight: 600; color: var(--brand); }
.ai-action p { margin: 6px 0 0; color: var(--ink-4); font-size: 11px; }
.ai-action-btns { display: flex; gap: 8px; margin-top: 9px; }
.ai-action-btns button { flex: 1; height: 30px; border-radius: var(--radius-s); font-size: 12px; cursor: pointer; }
.ai-action-btns .ok { border: 0; background: var(--ai); color: #fff; font-weight: 600; }
.ai-action-btns .ghost { border: 1px solid var(--line-strong); background: var(--surface); color: var(--ink-3); }
.ai-action small { display: block; margin-top: 8px; color: var(--ink-4); font-size: 11px; }

/* ---------- Agent 订单确认卡 ---------- */
.ai-action-btns.order { flex-wrap: wrap; }
.ai-action-btns.order button { flex: 1 1 40%; }
.ai-action-btns.order .ghost { flex: 1 1 100%; }
.ai-action-btns .pay { background: var(--brand); }
.ai-order-lines { display: grid; gap: 5px; margin: 9px 0 0; padding: 0; list-style: none; }
.ai-order-lines li { display: flex; gap: 10px; justify-content: space-between; font-size: 12px; color: var(--ink-2); }
.ai-order-lines li span { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ai-order-lines li em { flex: none; font-style: normal; color: var(--ink); }
.ai-order-addr { margin-top: 9px; padding-top: 9px; border-top: 1px dashed var(--line); font-size: 12px; color: var(--ink-2); }
.ai-order-addr b { margin-right: 6px; color: var(--ink); }
.ai-order-addr small { display: block; margin-top: 3px; color: var(--ink-4); font-size: 11px; line-height: 1.5; }
.ai-order-sum { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 12px; margin-top: 9px; font-size: 11px; color: var(--ink-4); }
.ai-order-sum b { margin-left: auto; color: var(--brand); font-size: 15px; }
.ai-order-link {
  display: inline-flex; align-items: center; gap: 3px; margin-top: 8px; padding: 0;
  border: 0; background: none; color: var(--ai); font-size: 12px; font-weight: 600; cursor: pointer;
}
.ai-trace { display: flex; flex-wrap: wrap; gap: 5px; margin-top: 8px; }
.ai-trace span { padding: 2px 6px; border-radius: 3px; background: #eef1f6; color: var(--ink-4); font-size: 10px; }
.ai-trace span.bad { background: var(--brand-soft); color: var(--brand); }

/* ---------- 多 Agent 协作轨迹 ---------- */
.ai-stages { display: flex; flex-wrap: wrap; gap: 4px; margin-top: 7px; }
.ai-stage {
  display: inline-flex; align-items: center; gap: 4px; padding: 2px 6px; border-radius: 4px;
  background: #eef1f6; color: var(--ink-3); font-size: 10px; line-height: 1.6; white-space: nowrap;
}
.ai-stage em { font-style: normal; color: var(--ink-4); font-size: 10px; }
.ai-stage.model { background: #e9ecff; color: var(--ai); }
.ai-stage.model em { color: var(--ai); opacity: .75; }
.ai-stage.off { opacity: .42; }
.ai-cites { margin-top: 8px; border: 1px solid var(--line); border-radius: 6px; background: var(--surface-2); }
.ai-cites summary { padding: 6px 10px; color: var(--ink-3); font-size: 11px; cursor: pointer; }
.ai-cites ul { display: flex; flex-direction: column; gap: 8px; margin: 0; padding: 0 10px 10px; list-style: none; }
.ai-cites li { padding-top: 8px; border-top: 1px dashed var(--line); }
.ai-cites li:first-child { padding-top: 0; border-top: 0; }
.cite-head { display: flex; align-items: baseline; justify-content: space-between; gap: 8px; }
.cite-head b { color: var(--ink-1); font-size: 12px; font-weight: 600; }
.cite-head small { color: var(--ink-4); font-size: 10px; }
.ai-cites p { margin: 4px 0 0; color: var(--ink-3); font-size: 11px; line-height: 1.6; }
.typing { display: flex; align-items: center; gap: 4px; color: var(--ink-4); }
.typing i { width: 4px; height: 4px; border-radius: 50%; background: var(--ink-4); animation: blink 1s infinite; }
.typing i:nth-child(2) { animation-delay: .2s; }
.typing i:nth-child(3) { animation-delay: .4s; }
@keyframes blink { 0%, 100% { opacity: .25; } 50% { opacity: 1; } }
.ai-input { display: flex; gap: 8px; padding: 12px 14px; border-top: 1px solid var(--line); }
.ai-input input { flex: 1; min-width: 0; height: 38px; padding: 0 12px; border: 1px solid var(--line-strong); border-radius: var(--radius-m); outline: none; font-size: 13px; }
.ai-input input:focus { border-color: var(--ai); }
.ai-input button { width: 64px; border: 0; border-radius: var(--radius-m); background: var(--ai); color: #fff; font-size: 13px; font-weight: 600; cursor: pointer; }
.ai-input button:disabled { opacity: .5; cursor: wait; }
.ai-disclaimer { padding: 0 14px 10px; color: var(--ink-4); font-size: 10px; text-align: center; }

.panel-enter-active, .panel-leave-active { transition: opacity .18s ease, transform .18s ease; }
.panel-enter-from, .panel-leave-to { opacity: 0; transform: translateY(10px); }

/* ---------- 响应式 ---------- */
@media (max-width: 1080px) {
  .nav-note { display: none; }
  .footer-grid { grid-template-columns: 1fr 1fr; }
}
@media (max-width: 900px) {
  .masthead-inner { flex-wrap: wrap; gap: 14px; }
  .search-block { order: 3; max-width: none; width: 100%; }
  .masthead-actions { margin-left: auto; }
  .nav-links { gap: 18px; padding-left: 14px; overflow-x: auto; flex-wrap: nowrap; scrollbar-width: none; }
  .nav-links::-webkit-scrollbar { display: none; }
  .all-categories { width: auto; padding: 0 14px; font-size: 14px; white-space: nowrap; flex: none; }
  .all-categories .caret { display: none; }
  .welcome { display: none; }
}
@media (max-width: 640px) {
  .topbar-inner { height: 30px; }
  .topbar-nav { gap: 12px; }
  .brand-text small { display: none; }
  .cart-entry span { display: none; }
  .cart-entry { padding: 0 12px; }
  .ai-panel { right: 10px; left: 10px; width: auto; bottom: 76px; height: 70vh; }
  .ai-fab { right: 14px; bottom: 14px; height: 42px; padding: 0 14px; }
  .footer-grid { grid-template-columns: 1fr; gap: 22px; padding: 26px 0; }
}
</style>
