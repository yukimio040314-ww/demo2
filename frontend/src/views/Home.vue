<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ArrowRight, Clock, Close, Filter, MagicStick, Search, ShoppingCart } from '@element-plus/icons-vue'
import http from '../api/http'
import { handleProductImageError, resolveProductImage } from '../utils/productImages'
import CompareDialog from '../components/CompareDialog.vue'

type Product = { id: number; name: string; brand?: string; mainImage?: string; price: number; sales?: number; categoryId?: number; stock?: number; tag?: string }
type Category = { id: number; name: string; emoji?: string }

const route = useRoute()
const router = useRouter()

const categories: Category[] = [
  { id: 0, name: '全部商品' },
  { id: 1, name: '数码科技' },
  { id: 2, name: '家居生活' },
  { id: 3, name: '服饰出行' }
]
const scenes = [
  { name: '降噪耳机', keyword: '耳机' },
  { name: '智能穿戴', keyword: '手环' },
  { name: '居家好物', keyword: '灯' },
  { name: '通勤出行', keyword: '背包' },
  { name: '提神办公', keyword: '咖啡' },
  { name: '效率工具', keyword: '手写板' }
]
const quickEntries = [
  { label: '数码科技', sub: '耳机 · 手环', categoryId: 1, tone: 'blue' },
  { label: '家居生活', sub: '灯具 · 咖啡', categoryId: 2, tone: 'amber' },
  { label: '服饰出行', sub: '针织 · 背包', categoryId: 3, tone: 'green' },
  { label: '限时好价', sub: '今日直降', anchor: '#flash', tone: 'red' },
  { label: 'AI 智能导购', sub: '说出预算', anchor: '#ai-guide', tone: 'indigo' },
  { label: '我的订单', sub: '查看物流', route: '/orders', tone: 'slate' }
]

type NlChip = { field: 'keyword' | 'categoryId' | 'brand' | 'minPrice' | 'maxPrice' | 'sort'; label: string; value: any }
type NlFilters = { keyword?: string | null; categoryId?: number | null; brand?: string | null; minPrice?: number | null; maxPrice?: number | null; sort?: string | null }

const products = ref<Product[]>([])
const keyword = ref(typeof route.query.q === 'string' ? route.query.q : '')
const category = ref(0)
const sort = ref('recommend')
const loading = ref(false)
const filterOpen = ref(false)
/* 自然语言搜索状态 */
const nlChips = ref<NlChip[]>([])
const nlFilters = ref<NlFilters | null>(null)
const nlSource = ref('')
const nlApplied = ref(false)
const nlTotal = ref(0)
const nlText = ref('')
const sourceLabel: Record<string, string> = { LLM: 'AI 理解', RULE: '规则解析', FALLBACK: '关键词降级', MANUAL: '手动调整' }

/* 自然语言模式下服务端已完成关键词/类目/价格过滤，前端只做排序切换 */
const visibleProducts = computed(() => {
  const list = nlApplied.value
    ? [...products.value]
    : products.value
      .filter(item => !keyword.value || `${item.name}${item.brand || ''}`.toLowerCase().includes(keyword.value.toLowerCase()))
      .filter(item => !category.value || item.categoryId === category.value)
  return list.sort((a, b) => sort.value === 'priceAsc' ? a.price - b.price
    : sort.value === 'priceDesc' ? b.price - a.price
      : sort.value === 'sales' ? (b.sales || 0) - (a.sales || 0)
        : (b.sales || 0) - (a.sales || 0))
})

const flashProducts = computed(() => [...products.value].sort((a, b) => (b.sales || 0) - (a.sales || 0)).slice(0, 4))
const heroProduct = computed(() => flashProducts.value[0])
const categoryCount = computed(() => {
  const map: Record<number, number> = {}
  products.value.forEach(item => { if (item.categoryId) map[item.categoryId] = (map[item.categoryId] || 0) + 1 })
  return map
})
const salesTotal = computed(() => products.value.reduce((sum, item) => sum + (item.sales || 0), 0))

function money(value: number) {
  const [int, dec = '00'] = Number(value || 0).toFixed(2).split('.')
  return { int: int.replace(/\B(?=(\d{3})+(?!\d))/g, ','), dec }
}
function toProduct(item: any): Product {
  return { ...item, mainImage: resolveProductImage(item), price: Number(item.price) }
}
function resetNl() {
  nlApplied.value = false; nlChips.value = []; nlFilters.value = null; nlSource.value = ''; nlTotal.value = 0; nlText.value = ''
}
async function loadProducts() {
  loading.value = true
  resetNl()
  try {
    const response = await http.get('/products', { params: { page: 1, size: 40, keyword: keyword.value || undefined, categoryId: category.value || undefined } })
    products.value = (response.data?.data?.records || []).map(toProduct)
  } catch (error: any) {
    ElMessage.error(error.message || '商品加载失败')
  } finally {
    loading.value = false
  }
}
/* 自然语言搜索：解析结果直接驱动分页查询，条件以可删除的标签呈现 */
async function runNlSearch(text: string) {
  const query = text.trim()
  if (!query) { loadProducts(); return }
  loading.value = true
  try {
    const response = await http.post('/products/nl-search', { query, page: 1, size: 40 })
    const data = response.data?.data
    if (!data) { await loadProducts(); return }
    products.value = (data.result?.records || []).map(toProduct)
    nlTotal.value = data.result?.total || 0
    nlChips.value = data.chips || []
    nlFilters.value = data.resolved || null
    nlSource.value = data.source || ''
    nlText.value = query
    nlApplied.value = true
    keyword.value = ''
    category.value = 0
    const resolvedSort = data.resolved?.sort
    sort.value = resolvedSort === 'sales' ? 'sales' : resolvedSort === 'price_asc' ? 'priceAsc' : resolvedSort === 'price_desc' ? 'priceDesc' : 'recommend'
  } catch (error: any) {
    // 接口异常时退回普通搜索，保证用户仍能看到结果
    ElMessage.warning(error.message || 'AI 解析不可用，已切换为普通搜索')
    await loadProducts()
  } finally {
    loading.value = false
  }
}
/** 删除一个标签后改走普通分页接口，不再调用模型 */
async function applyFilters(filters: NlFilters, chips: NlChip[]) {
  nlFilters.value = filters
  nlChips.value = chips
  nlSource.value = 'MANUAL'
  loading.value = true
  try {
    const response = await http.get('/products', {
      params: {
        page: 1, size: 40,
        keyword: filters.keyword || undefined,
        categoryId: filters.categoryId || undefined,
        brand: filters.brand || undefined,
        minPrice: filters.minPrice ?? undefined,
        maxPrice: filters.maxPrice ?? undefined,
        sort: filters.sort || undefined
      }
    })
    products.value = (response.data?.data?.records || []).map(toProduct)
    nlTotal.value = response.data?.data?.total || 0
    nlApplied.value = chips.length > 0
    if (!nlApplied.value) resetNl()
  } catch (error: any) {
    ElMessage.error(error.message || '商品加载失败')
  } finally {
    loading.value = false
  }
}
function removeChip(chip: NlChip) {
  const next: NlFilters = { ...(nlFilters.value || {}) }
  if (chip.field === 'sort') next.sort = null
  else if (chip.field === 'categoryId') next.categoryId = null
  else if (chip.field === 'minPrice') next.minPrice = null
  else if (chip.field === 'maxPrice') next.maxPrice = null
  else if (chip.field === 'brand') next.brand = null
  else next.keyword = null
  applyFilters(next, nlChips.value.filter(item => item.field !== chip.field))
  if (chip.field === 'sort') sort.value = 'recommend'
}
function clearNl() { resetNl(); loadProducts() }
function chooseCategory(id: number) { resetNl(); category.value = id; keyword.value = ''; loadProducts() }
function chooseScene(item: { name: string; keyword: string }) { resetNl(); keyword.value = item.keyword; category.value = 0; router.push({ path: '/', query: { q: item.keyword } }); loadProducts() }
function pickSort(value: string) {
  sort.value = value
  if (!nlApplied.value) return
  // 排序切换等同修改条件：走普通分页接口，保留其余结构化条件
  const next: NlFilters = { ...(nlFilters.value || {}) }
  next.sort = value === 'sales' ? 'sales' : value === 'priceAsc' ? 'price_asc' : value === 'priceDesc' ? 'price_desc' : null
  const chips = nlChips.value.filter(item => item.field !== 'sort')
  if (next.sort) chips.push({ field: 'sort', label: value === 'sales' ? '按销量优先' : value === 'priceAsc' ? '价格从低到高' : '价格从高到低', value: next.sort })
  applyFilters(next, chips)
}
function clearSearch() { resetNl(); keyword.value = ''; router.push({ path: '/' }); loadProducts() }
function openProduct(product: Product) { router.push(`/products/${product.id}`) }

/* ---------------- 商品对比 ---------------- */
const compareLimit = 4
const compareIds = ref<number[]>(loadCompareIds())
const compareOpen = ref(false)
function loadCompareIds(): number[] {
  try {
    const raw = sessionStorage.getItem('mall_compare_ids')
    const parsed = raw ? JSON.parse(raw) : []
    return Array.isArray(parsed) ? parsed.filter((id) => typeof id === 'number') : []
  } catch { return [] }
}
function persistCompare() { sessionStorage.setItem('mall_compare_ids', JSON.stringify(compareIds.value)) }
function isCompared(id: number) { return compareIds.value.includes(id) }
function toggleCompare(product: Product) {
  const index = compareIds.value.indexOf(product.id)
  if (index >= 0) compareIds.value.splice(index, 1)
  else if (compareIds.value.length >= compareLimit) { ElMessage.warning(`一次最多对比 ${compareLimit} 件商品`); return }
  else compareIds.value.push(product.id)
  persistCompare()
}
function removeCompare(id: number) {
  compareIds.value = compareIds.value.filter((item) => item !== id)
  persistCompare()
  if (!compareIds.value.length) compareOpen.value = false
}
function openCompare() {
  if (compareIds.value.length < 2) { ElMessage.info('至少选择 2 件商品才能对比'); return }
  compareOpen.value = true
}
function clearCompare() { compareIds.value = []; persistCompare(); compareOpen.value = false }
async function addToCart(product: Product) {
  if (!localStorage.getItem('mall_token')) { ElMessage.info('登录后即可加入购物车'); router.push('/login'); return }
  try {
    await http.post('/cart', { productId: product.id, quantity: 1 })
    ElMessage.success('已加入购物车')
  } catch (error: any) { ElMessage.error(error.message || '加入购物车失败') }
}
function goEntry(entry: any) {
  if (entry.route) router.push(entry.route)
  else if (entry.categoryId) { chooseCategory(entry.categoryId); document.querySelector('.product-floor')?.scrollIntoView({ behavior: 'smooth' }) }
  else if (entry.anchor) document.querySelector(entry.anchor)?.scrollIntoView({ behavior: 'smooth' })
}
function openAi(prompt?: string) { window.dispatchEvent(new CustomEvent('mall:open-ai', { detail: { prompt } })) }
function scrollToProducts() { document.querySelector('.product-floor')?.scrollIntoView({ behavior: 'smooth' }) }

watch(() => [route.query.q, route.query.nl], ([value, nl]) => {
  keyword.value = typeof value === 'string' ? value : ''
  if (nl === '1' && typeof value === 'string' && value.trim()) runNlSearch(value)
  else loadProducts()
})
onMounted(() => {
  const q = typeof route.query.q === 'string' ? route.query.q : ''
  if (route.query.nl === '1' && q.trim()) runNlSearch(q)
  else loadProducts()
})
</script>

<template>
  <div class="home">
    <!-- ============ 首屏：分类侧栏 + 主视觉 ============ -->
    <section class="shell stage">
      <aside class="cate-panel">
        <p class="cate-caption">全部分类</p>
        <button
          v-for="item in categories" :key="item.id"
          :class="['cate-item', { active: category === item.id }]"
          @click="chooseCategory(item.id)"
        >
          <span>{{ item.name }}</span>
          <small v-if="item.id">{{ categoryCount[item.id] || 0 }} 件</small>
          <small v-else>{{ products.length }} 件</small>
          <el-icon><ArrowRight /></el-icon>
        </button>

        <p class="cate-caption">场景直达</p>
        <div class="scene-list">
          <button v-for="scene in scenes" :key="scene.name" @click="chooseScene(scene)">{{ scene.name }}</button>
        </div>

        <div class="cate-foot">
          <b>{{ salesTotal.toLocaleString() }}+</b>
          <small>累计成交件数</small>
        </div>
      </aside>

      <div class="stage-main">
        <div class="hero">
          <div class="hero-copy">
            <span class="hero-tag"><el-icon><MagicStick /></el-icon>AI 深度参与每一次选购</span>
            <h1>不是更多商品，<br />而是<em>更合适的那一件</em></h1>
            <p>告诉 Agent 你的预算和使用场景，它会读参数、比价格、讲清楚差别。</p>
            <div class="hero-actions">
              <button class="m-btn m-btn--primary m-btn--lg" @click="openAi('预算 800 元以内，推荐一款通勤用的降噪耳机')">
                让 AI 帮我选<el-icon><ArrowRight /></el-icon>
              </button>
              <button class="m-btn m-btn--lg" @click="scrollToProducts">浏览全部商品</button>
            </div>
            <div class="hero-metrics">
              <div><b>{{ products.length }}</b><small>在售商品</small></div>
              <div><b>12,800+</b><small>导购对话</small></div>
              <div><b>98%</b><small>售后一次解决</small></div>
            </div>
          </div>
          <div v-if="heroProduct" class="hero-feature" @click="openProduct(heroProduct)">
            <span class="feature-flag">AI 本周热荐</span>
            <img :src="heroProduct.mainImage" :alt="heroProduct.name" @error="handleProductImageError($event, heroProduct)" />
            <div class="feature-info">
              <small>{{ heroProduct.brand || 'SELECTED' }}</small>
              <b>{{ heroProduct.name }}</b>
              <div class="feature-price">
                <span class="m-price m-price--md"><span class="symbol">¥</span><span class="int">{{ money(heroProduct.price).int }}</span><span class="dec">.{{ money(heroProduct.price).dec }}</span></span>
                <span class="sales">已售 {{ (heroProduct.sales || 0).toLocaleString() }}</span>
              </div>
            </div>
          </div>
        </div>

        <!-- 金刚区 -->
        <div class="quick-grid">
          <button v-for="entry in quickEntries" :key="entry.label" :class="['quick-item', entry.tone]" @click="goEntry(entry)">
            <span class="quick-dot"></span>
            <span class="quick-text"><b>{{ entry.label }}</b><small>{{ entry.sub }}</small></span>
          </button>
        </div>
      </div>
    </section>

    <!-- ============ 限时好价 ============ -->
    <section id="flash" class="shell flash">
      <div class="flash-head">
        <div class="flash-title">
          <h2>限时好价</h2>
          <span class="flash-clock"><el-icon><Clock /></el-icon>今日 24:00 结束</span>
        </div>
        <p>热销榜实时同步 · 库存与价格以商品详情为准</p>
        <button class="m-btn m-btn--sm" @click="pickSort('sales')">按销量查看</button>
      </div>
      <div class="flash-row">
        <article v-for="item in flashProducts" :key="item.id" class="flash-card" @click="openProduct(item)">
          <div class="flash-media"><img :src="item.mainImage" :alt="item.name" @error="handleProductImageError($event, item)" /></div>
          <div class="flash-info">
            <p class="flash-name">{{ item.name }}</p>
            <div class="flash-price">
              <span class="m-price m-price--sm"><span class="symbol">¥</span><span class="int">{{ money(item.price).int }}</span><span class="dec">.{{ money(item.price).dec }}</span></span>
              <span class="flash-sales">已售 {{ (item.sales || 0).toLocaleString() }}</span>
            </div>
          </div>
        </article>
      </div>
    </section>

    <!-- ============ 商品楼层 ============ -->
    <section id="recommend" class="shell product-floor">
      <div class="floor-head">
        <div class="floor-title">
          <template v-if="nlApplied">
            <h2>AI 理解的筛选结果</h2>
            <span class="nl-source">{{ sourceLabel[nlSource] || nlSource }}</span>
            <span>{{ nlTotal }} 件商品</span>
            <button class="clear-search" @click="clearNl">清除全部</button>
          </template>
          <template v-else>
            <h2>{{ keyword ? `“${keyword}”的搜索结果` : '为你精选' }}</h2>
            <span>{{ visibleProducts.length }} 件商品</span>
            <button v-if="keyword" class="clear-search" @click="clearSearch">清除筛选</button>
          </template>
        </div>
        <div class="floor-tools">
          <div class="sort-tabs">
            <button :class="{ active: sort === 'recommend' }" @click="pickSort('recommend')">综合</button>
            <button :class="{ active: sort === 'sales' }" @click="pickSort('sales')">销量</button>
            <button :class="{ active: sort === 'priceAsc' }" @click="pickSort('priceAsc')">价格↑</button>
            <button :class="{ active: sort === 'priceDesc' }" @click="pickSort('priceDesc')">价格↓</button>
          </div>
          <button class="filter-toggle" @click="filterOpen = !filterOpen">
            <el-icon><Filter /></el-icon>筛选
          </button>
        </div>
      </div>

      <div v-if="nlApplied" class="nl-bar">
        <span class="nl-quote">“{{ nlText }}”</span>
        <span class="nl-arrow">→</span>
        <button v-for="chip in nlChips" :key="chip.field" class="nl-chip" @click="removeChip(chip)">
          {{ chip.label }}<el-icon><Close /></el-icon>
        </button>
        <span v-if="!nlChips.length" class="nl-none">未识别出结构化条件，已按关键词搜索</span>
        <span class="nl-tip">点标签可移除条件</span>
      </div>

      <div v-if="filterOpen" class="filter-bar">
        <div class="filter-row">
          <span class="filter-label">分类</span>
          <button v-for="item in categories" :key="item.id" :class="['chip', { active: category === item.id }]" @click="chooseCategory(item.id)">{{ item.name }}</button>
        </div>
        <div class="filter-row">
          <span class="filter-label">场景</span>
          <button v-for="scene in scenes" :key="scene.name" class="chip" @click="chooseScene(scene)">{{ scene.name }}</button>
        </div>
      </div>

      <div v-if="loading" class="p-grid">
        <div v-for="i in 10" :key="i" class="p-card skeleton-card">
          <div class="skeleton" style="height: 200px"></div>
          <div class="skeleton" style="height: 14px; margin: 12px 0 8px"></div>
          <div class="skeleton" style="height: 20px; width: 40%"></div>
        </div>
      </div>

      <div v-else-if="visibleProducts.length" class="p-grid">
        <article v-for="item in visibleProducts" :key="item.id" class="p-card" @click="openProduct(item)">
          <div class="p-media">
            <img :src="item.mainImage" :alt="item.name" @error="handleProductImageError($event, item)" />
            <span v-if="(item.sales || 0) > 1000" class="p-badge">热销</span>
            <span v-if="item.stock !== undefined && item.stock <= 5 && item.stock > 0" class="p-badge p-badge--warn">仅剩 {{ item.stock }} 件</span>
            <button class="p-quick" @click.stop="addToCart(item)"><el-icon><ShoppingCart /></el-icon>加入购物车</button>
          </div>
          <div class="p-body">
            <h3 class="p-title">{{ item.name }}</h3>
            <div class="p-price">
              <span class="m-price m-price--md"><span class="symbol">¥</span><span class="int">{{ money(item.price).int }}</span><span class="dec">.{{ money(item.price).dec }}</span></span>
              <span class="p-sales">已售 {{ (item.sales || 0).toLocaleString() }}</span>
            </div>
            <div class="p-meta">
              <span class="m-tag">{{ item.brand || '平台精选' }}</span>
              <span class="m-tag">包邮</span>
              <span class="m-tag">7 天无理由</span>
            </div>
            <div class="p-compare">
              <button :class="{ active: isCompared(item.id) }" @click.stop="toggleCompare(item)">
                {{ isCompared(item.id) ? '已加入对比' : '加入对比' }}
              </button>
            </div>
          </div>
        </article>
      </div>

      <div v-else class="m-empty">
        <span class="icon"><el-icon><Search /></el-icon></span>
        <p>没有找到匹配的商品</p>
        <button class="m-btn m-btn--sm" @click="clearSearch">查看全部商品</button>
      </div>
    </section>

    <!-- ============ AI 专区 ============ -->
    <section id="ai-guide" class="shell ai-zone">
      <div class="ai-zone-inner">
        <div class="ai-zone-copy">
          <span class="ai-zone-tag">AGENT CAPABILITY</span>
          <h2>把"挑东西"这件事，交给会解释的 Agent</h2>
          <p>它不只是关键词匹配。预算、场景、参数偏好会被拆成结构化条件，再回到商品库逐条比对，给出可核对的理由。</p>
          <div class="ai-samples">
            <button @click="openAi('预算 500 元以内，通勤路上听播客，推荐耳机')">“500 元以内通勤耳机”</button>
            <button @click="openAi('帮我对比两款咖啡机，主要看便携和清洗难度')">“对比两款咖啡机”</button>
            <button @click="openAi('我的订单到哪了')">“我的订单到哪了”</button>
          </div>
        </div>
        <div class="ai-zone-cards">
          <div class="ai-cap"><span>01</span><b>意图理解</b><p>把自然语言拆成预算、类目、场景等可执行条件。</p></div>
          <div class="ai-cap"><span>02</span><b>数据可查</b><p>推荐来自真实在售商品，参数与库存实时读取。</p></div>
          <div class="ai-cap"><span>03</span><b>售后闭环</b><p>订单查询、售后进度由工具调用完成，不靠编造。</p></div>
        </div>
      </div>
    </section>

    <!-- 服务承诺由页脚统一承载，避免页面内重复出现 -->
  </div>
  <div v-if="compareIds.length" class="cmp-bar">
    <span>已选 <b>{{ compareIds.length }}</b> 件</span>
    <button class="cmp-bar-go" @click="openCompare">开始对比</button>
    <button class="cmp-bar-clear" @click="clearCompare">清空</button>
  </div>
  <CompareDialog v-model="compareOpen" :ids="compareIds" @remove="removeCompare" />
</template>

<style scoped>
.home { padding-bottom: 8px; }

/* ---------- 首屏 ---------- */
.stage { display: grid; grid-template-columns: 208px 1fr; gap: 16px; padding-top: 16px; }

.cate-panel {
  display: flex; flex-direction: column; padding: 14px 0 0;
  border: 1px solid var(--line); border-radius: var(--radius-l); background: var(--surface);
}
.cate-caption { padding: 0 16px 8px; color: var(--ink-4); font-size: 11px; letter-spacing: .08em; }
.cate-item {
  display: flex; align-items: center; gap: 6px; width: 100%; padding: 9px 16px;
  border: 0; background: none; color: var(--ink-2); font-size: 13px; text-align: left; cursor: pointer;
  border-left: 2px solid transparent;
}
.cate-item span { flex: 1; }
.cate-item small { color: var(--ink-4); font-size: 11px; }
.cate-item .el-icon { font-size: 11px; color: var(--ink-4); opacity: 0; }
.cate-item:hover { background: var(--surface-2); color: var(--brand); }
.cate-item:hover .el-icon { opacity: 1; }
.cate-item.active { border-left-color: var(--brand); background: var(--brand-soft); color: var(--brand); font-weight: 600; }
.scene-list { display: flex; flex-wrap: wrap; gap: 6px; padding: 0 12px 12px; }
.scene-list button { padding: 4px 8px; border: 1px solid var(--line); border-radius: var(--radius-xs); background: var(--surface); color: var(--ink-3); font-size: 12px; cursor: pointer; }
.scene-list button:hover { border-color: var(--brand); color: var(--brand); }
.cate-foot { margin-top: auto; padding: 14px 16px; border-top: 1px solid var(--line); background: var(--surface-2); border-radius: 0 0 var(--radius-l) var(--radius-l); }
.cate-foot b { display: block; color: var(--brand); font-size: 20px; font-weight: 700; }
.cate-foot small { color: var(--ink-4); font-size: 11px; }

.stage-main { display: flex; flex-direction: column; gap: 14px; min-width: 0; }

.hero {
  display: grid; grid-template-columns: 1fr 300px; gap: 24px; min-height: 340px;
  padding: 32px; border: 1px solid var(--line); border-radius: var(--radius-l);
  background: linear-gradient(120deg, #fff 0%, #fff 55%, #f7f8fa 100%);
}
.hero-copy { display: flex; flex-direction: column; justify-content: center; }
.hero-tag {
  display: inline-flex; align-items: center; gap: 5px; align-self: flex-start;
  padding: 4px 9px; border: 1px solid #dfe2fb; border-radius: var(--radius-pill);
  background: var(--ai-soft); color: var(--ai); font-size: 11px; font-weight: 600;
}
.hero h1 { margin: 14px 0 10px; font-size: 34px; line-height: 1.28; letter-spacing: -.03em; font-weight: 700; color: var(--ink); }
.hero h1 em { color: var(--brand); font-style: normal; }
.hero-copy > p { max-width: 420px; color: var(--ink-3); font-size: 13px; line-height: 1.8; }
.hero-actions { display: flex; gap: 10px; margin-top: 22px; }
.hero-metrics { display: flex; gap: 34px; margin-top: 28px; }
.hero-metrics b { display: block; font-size: 18px; font-weight: 700; color: var(--ink); }
.hero-metrics small { color: var(--ink-4); font-size: 11px; }

.hero-feature { position: relative; align-self: center; cursor: pointer; }
.hero-feature img { width: 100%; height: 210px; object-fit: cover; border-radius: var(--radius-m); }
.feature-flag {
  position: absolute; top: 10px; left: 10px; z-index: 1; padding: 3px 8px;
  border-radius: var(--radius-xs); background: var(--brand); color: #fff; font-size: 11px; font-weight: 600;
}
.feature-info { padding: 10px 2px 0; }
.feature-info small { color: var(--ink-4); font-size: 10px; letter-spacing: .08em; }
.feature-info b { display: block; margin: 2px 0 4px; font-size: 14px; font-weight: 600; }
.feature-price { display: flex; align-items: baseline; justify-content: space-between; }
.feature-price .sales { color: var(--ink-4); font-size: 11px; }

/* ---------- 金刚区 ---------- */
.quick-grid { display: grid; grid-template-columns: repeat(6, 1fr); gap: 12px; }
.quick-item {
  display: flex; align-items: center; gap: 9px; padding: 12px;
  border: 1px solid var(--line); border-radius: var(--radius-m); background: var(--surface);
  cursor: pointer; text-align: left; transition: border-color .15s, box-shadow .15s, transform .15s;
}
.quick-item:hover { border-color: var(--brand-line); box-shadow: var(--shadow-m); transform: translateY(-1px); }
.quick-dot { width: 8px; height: 8px; border-radius: 2px; background: var(--ink-4); flex: none; }
.quick-text { display: block; min-width: 0; }
.quick-text b { display: block; font-size: 13px; font-weight: 600; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.quick-text small { display: block; color: var(--ink-4); font-size: 11px; white-space: nowrap; }
.quick-item.blue .quick-dot { background: #3b82f6; }
.quick-item.amber .quick-dot { background: #f59e0b; }
.quick-item.green .quick-dot { background: #10b981; }
.quick-item.red .quick-dot { background: var(--brand); }
.quick-item.indigo .quick-dot { background: var(--ai); }
.quick-item.slate .quick-dot { background: #64748b; }

/* ---------- 限时好价 ---------- */
.flash { margin-top: 34px; border: 1px solid var(--line); border-radius: var(--radius-l); background: var(--surface); overflow: hidden; }
.flash-head { display: flex; align-items: center; gap: 18px; padding: 16px 20px; border-bottom: 1px solid var(--line); background: linear-gradient(90deg, #fff3f2, #fff 42%); }
.flash-title { display: flex; align-items: center; gap: 12px; }
.flash-title h2 { font-size: 20px; font-weight: 700; color: var(--ink); }
.flash-clock { display: inline-flex; align-items: center; gap: 4px; padding: 2px 8px; border-radius: var(--radius-xs); background: var(--brand); color: #fff; font-size: 11px; }
.flash-head > p { flex: 1; color: var(--ink-4); font-size: 12px; }
.flash-row { display: grid; grid-template-columns: repeat(4, 1fr); }
.flash-card { display: flex; gap: 12px; padding: 16px 20px; border-right: 1px solid var(--line); cursor: pointer; transition: background .15s; }
.flash-card:last-child { border-right: 0; }
.flash-card:hover { background: var(--surface-2); }
.flash-media { width: 74px; height: 74px; flex: none; border-radius: var(--radius-m); overflow: hidden; background: var(--surface-2); }
.flash-media img { width: 100%; height: 100%; object-fit: cover; }
.flash-info { min-width: 0; display: flex; flex-direction: column; justify-content: space-between; }
.flash-name { display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; font-size: 13px; color: var(--ink-2); line-height: 1.45; }
.flash-price { display: flex; align-items: baseline; justify-content: space-between; gap: 6px; }
.flash-sales { color: var(--ink-4); font-size: 11px; }

/* ---------- 商品楼层 ---------- */
.product-floor { margin-top: 40px; }
.floor-head { display: flex; align-items: flex-end; justify-content: space-between; gap: 20px; margin-bottom: 16px; }
.floor-title { display: flex; align-items: baseline; gap: 12px; }
.floor-title h2 { font-size: 24px; font-weight: 700; letter-spacing: -.01em; }
.floor-title span { color: var(--ink-4); font-size: 12px; }
.clear-search { border: 0; background: none; color: var(--ai); font-size: 12px; cursor: pointer; text-decoration: underline; }

/* ---------- 自然语言条件标签 ---------- */
.nl-bar { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; margin: 12px 0 16px; padding: 12px 16px; border: 1px solid #dfe3fb; border-radius: var(--radius-l); background: var(--ai-soft); }
.nl-quote { max-width: 320px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--ink-2); font-size: 13px; }
.nl-arrow { color: var(--ink-4); font-size: 12px; }
.nl-chip { display: inline-flex; align-items: center; gap: 5px; height: 28px; padding: 0 10px; border: 1px solid var(--ai); border-radius: 999px; background: #fff; color: var(--ai); font-size: 12px; cursor: pointer; transition: all .15s; }
.nl-chip:hover { background: var(--ai); color: #fff; }
.nl-chip .el-icon { font-size: 12px; }
.nl-none { color: var(--ink-3); font-size: 12px; }
.nl-tip { margin-left: auto; color: var(--ink-4); font-size: 11px; }
.nl-source { padding: 1px 6px; border-radius: 3px; background: #fff; color: var(--ai); font-size: 11px; }
.floor-tools { display: flex; align-items: center; gap: 10px; }
.sort-tabs { display: flex; border: 1px solid var(--line-strong); border-radius: var(--radius-m); overflow: hidden; background: var(--surface); }
.sort-tabs button { height: 32px; padding: 0 14px; border: 0; border-right: 1px solid var(--line); background: none; color: var(--ink-2); font-size: 13px; cursor: pointer; }
.sort-tabs button:last-child { border-right: 0; }
.sort-tabs button:hover { color: var(--brand); }
.sort-tabs button.active { background: var(--ink); color: #fff; }
.filter-toggle { display: inline-flex; align-items: center; gap: 5px; height: 32px; padding: 0 12px; border: 1px solid var(--line-strong); border-radius: var(--radius-m); background: var(--surface); color: var(--ink-2); font-size: 13px; cursor: pointer; }
.filter-toggle:hover { border-color: var(--brand); color: var(--brand); }

.filter-bar { margin-bottom: 14px; padding: 12px 16px; border: 1px solid var(--line); border-radius: var(--radius-m); background: var(--surface); }
.filter-row { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; padding: 5px 0; }
.filter-label { width: 44px; color: var(--ink-4); font-size: 12px; }
.chip { padding: 4px 12px; border: 1px solid var(--line); border-radius: var(--radius-pill); background: var(--surface); color: var(--ink-2); font-size: 12px; cursor: pointer; }
.chip:hover { border-color: var(--brand); color: var(--brand); }
.chip.active { border-color: var(--brand); background: var(--brand-soft); color: var(--brand); font-weight: 600; }

.p-grid { display: grid; grid-template-columns: repeat(4, 1fr); gap: 14px; }
.p-card {
  display: flex; flex-direction: column; overflow: hidden; cursor: pointer;
  border: 1px solid var(--line); border-radius: var(--radius-l); background: var(--surface);
  transition: box-shadow .18s, transform .18s, border-color .18s;
}
.p-card:hover { border-color: var(--brand-line); box-shadow: var(--shadow-m); transform: translateY(-2px); }
.p-media { position: relative; aspect-ratio: 1 / 1; overflow: hidden; background: var(--surface-2); }
.p-media img { width: 100%; height: 100%; object-fit: cover; transition: transform .35s; }
.p-card:hover .p-media img { transform: scale(1.04); }
.p-badge { position: absolute; top: 8px; left: 8px; padding: 2px 6px; border-radius: var(--radius-xs); background: var(--brand); color: #fff; font-size: 10px; font-weight: 600; }
.p-badge--warn { left: auto; right: 8px; background: var(--warn); }
.p-quick {
  position: absolute; left: 8px; right: 8px; bottom: 8px; display: flex; align-items: center; justify-content: center; gap: 5px;
  height: 32px; border: 0; border-radius: var(--radius-m); background: rgba(22, 24, 29, .88); color: #fff;
  font-size: 12px; font-weight: 600; cursor: pointer; opacity: 0; transform: translateY(6px); transition: opacity .2s, transform .2s;
}
.p-card:hover .p-quick { opacity: 1; transform: translateY(0); }
.p-quick:hover { background: var(--brand); }
.p-body { display: flex; flex-direction: column; gap: 8px; padding: 12px 12px 14px; }
.p-title { display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; min-height: 40px; font-size: 13px; font-weight: 500; line-height: 1.5; color: var(--ink); }
.p-price { display: flex; align-items: baseline; justify-content: space-between; gap: 6px; }
.p-sales { color: var(--ink-4); font-size: 11px; }
.p-meta { display: flex; flex-wrap: wrap; gap: 4px; }
.skeleton-card { padding-bottom: 14px; }

/* ---------- AI 专区 ---------- */
.ai-zone { margin-top: 44px; }
.ai-zone-inner {
  display: grid; grid-template-columns: 1.15fr 1fr; gap: 40px; padding: 38px 40px;
  border-radius: var(--radius-l); background: linear-gradient(125deg, #14161b 0%, #1e2230 58%, #232a44 100%);
  color: #e8eaf3;
}
.ai-zone-tag { color: #8b93b8; font-size: 10px; letter-spacing: .18em; }
.ai-zone h2 { margin: 10px 0 12px; font-size: 26px; line-height: 1.4; color: #fff; letter-spacing: -.01em; }
.ai-zone-copy > p { max-width: 460px; color: #a9b0c8; font-size: 13px; line-height: 1.85; }
.ai-samples { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 22px; }
.ai-samples button { padding: 7px 12px; border: 1px solid #3a4160; border-radius: var(--radius-pill); background: rgba(255,255,255,.04); color: #cfd4e8; font-size: 12px; cursor: pointer; }
.ai-samples button:hover { border-color: var(--ai); color: #fff; background: rgba(75, 90, 228, .18); }
.ai-zone-cards { display: flex; flex-direction: column; gap: 10px; }
.ai-cap { padding: 14px 16px; border: 1px solid rgba(255,255,255,.08); border-radius: var(--radius-m); background: rgba(255,255,255,.03); }
.ai-cap span { color: var(--ai); font-size: 11px; font-weight: 700; letter-spacing: .1em; }
.ai-cap b { display: block; margin: 3px 0 4px; font-size: 14px; color: #fff; }
.ai-cap p { color: #9aa2bd; font-size: 12px; line-height: 1.6; }

/* ---------- 响应式 ---------- */
@media (max-width: 1180px) {
  .quick-grid { grid-template-columns: repeat(3, 1fr); }
  .flash-row { grid-template-columns: repeat(2, 1fr); }
  .flash-card:nth-child(2) { border-right: 0; }
  .flash-card:nth-child(n+3) { border-top: 1px solid var(--line); }
}
@media (max-width: 980px) {
  .stage { grid-template-columns: 1fr; }
  .cate-panel { display: none; }
  .hero { grid-template-columns: 1fr 240px; padding: 24px; }
  .hero h1 { font-size: 27px; }
  .ai-zone-inner { grid-template-columns: 1fr; padding: 28px; gap: 24px; }
  .p-grid { grid-template-columns: repeat(3, 1fr); }
}
@media (max-width: 760px) {
  .home { padding-bottom: 60px; }
  .hero { grid-template-columns: 1fr; }
  .hero h1 { font-size: 26px; }
  .hero-copy > p { font-size: 12px; }
  .hero-feature { display: none; }
  .p-grid { grid-template-columns: repeat(2, 1fr); gap: 10px; }
  .quick-grid { grid-template-columns: repeat(2, 1fr); }
  .flash-row { grid-template-columns: 1fr; }
  .flash-card { border-right: 0; border-top: 1px solid var(--line); }
  .flash-card:first-child { border-top: 0; }
  .floor-head { flex-direction: column; align-items: flex-start; gap: 12px; }
  .floor-tools { width: 100%; justify-content: space-between; }
  .hero-metrics { gap: 20px; }
}
.p-compare { margin-top: 10px; display: flex; justify-content: flex-end; }
.p-compare button { border: 1px solid var(--line-strong); background: var(--surface); color: var(--ink-3); font-size: 12px; padding: 4px 10px; border-radius: var(--radius-pill); cursor: pointer; }
.p-compare button:hover { border-color: var(--brand); color: var(--brand); }
.p-compare button.active { border-color: var(--brand); color: var(--brand); background: var(--brand-soft); }
.cmp-bar { position: fixed; left: 24px; bottom: 24px; z-index: 1500; display: flex; align-items: center; gap: 12px; background: var(--ink); color: #fff; padding: 10px 16px; border-radius: var(--radius-pill); box-shadow: var(--shadow-m); font-size: 13px; }
.cmp-bar b { color: #fff; }
.cmp-bar-go { border: 0; background: var(--brand); color: #fff; padding: 6px 14px; border-radius: var(--radius-pill); cursor: pointer; font-size: 13px; }
.cmp-bar-clear { border: 0; background: none; color: rgba(255, 255, 255, .7); cursor: pointer; font-size: 12px; }
</style>
