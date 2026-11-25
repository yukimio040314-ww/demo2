<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { ArrowLeft, ArrowRight, Edit, Goods, RefreshLeft, Service, ShoppingCart, Star, StarFilled, Van } from '@element-plus/icons-vue'
import http from '../api/http'
import { handleProductImageError, resolveProductImage } from '../utils/productImages'

type Product = {
  id: number; sellerId: number; categoryId: number; name: string; brand?: string
  description?: string; mainImage?: string; price: number; stock: number; sales?: number; status: number
}

const route = useRoute()
const router = useRouter()
const product = ref<Product>()
const loading = ref(false)
const saving = ref(false)
const quantity = ref(1)
const favorited = ref(false)
const activeTab = ref('detail')
const formRef = ref<FormInstance>()
const role = ref(localStorage.getItem('mall_role') || '')

const isSeller = computed(() => role.value === 'SELLER')
const isManageMode = computed(() => isSeller.value && route.query.edit === '1')
const canBuy = computed(() => product.value?.status === 1 && (product.value.stock || 0) > 0)
const displayImage = computed(() => resolveProductImage(product.value))
const categoryName = computed(() => ({ 1: '数码科技', 2: '家居生活', 3: '服饰出行' }[product.value?.categoryId || 0] || '平台精选'))

const form = reactive({ name: '', categoryId: 1, brand: '', description: '', mainImage: '', price: 0, stock: 0 })
const categories = [{ id: 1, name: '数码科技' }, { id: 2, name: '家居生活' }, { id: 3, name: '服饰出行' }]
const rules: FormRules = {
  name: [{ required: true, message: '请输入商品名称', trigger: 'blur' }, { max: 128, message: '商品名称不能超过 128 个字符', trigger: 'blur' }],
  categoryId: [{ required: true, message: '请选择商品分类', trigger: 'change' }],
  price: [{ required: true, type: 'number', min: 0.01, message: '请输入有效价格', trigger: 'change' }],
  stock: [{ required: true, type: 'number', min: 0, message: '库存不能小于 0', trigger: 'change' }]
}

function money(value: number) {
  const [int, dec = '00'] = Number(value || 0).toFixed(2).split('.')
  return { int: int.replace(/\B(?=(\d{3})+(?!\d))/g, ','), dec }
}
function fillForm(value: Product) {
  Object.assign(form, { name: value.name, categoryId: value.categoryId, brand: value.brand || '', description: value.description || '', mainImage: value.mainImage || '', price: Number(value.price), stock: value.stock })
}
async function load() {
  loading.value = true
  product.value = undefined
  try {
    const id = route.params.id
    const response = await http.get(isManageMode.value ? `/products/manage/${id}` : `/products/${id}`)
    product.value = response.data?.data
    if (product.value && isManageMode.value) fillForm(product.value)
    else await loadFavorite()
  } catch (error: any) {
    ElMessage.error(error.response?.data?.message || error.message || '商品详情加载失败')
  } finally {
    loading.value = false
  }
}
function goBack() { router.push(isManageMode.value ? '/workspace' : '/') }
/** 收藏状态单独查询：详情接口不掺入用户维度字段，避免缓存与响应结构复杂化。 */
async function loadFavorite() {
  if (!product.value?.id || !localStorage.getItem('mall_token')) return
  try {
    const response = await http.get(`/favorites/${product.value.id}/status`)
    favorited.value = response.data?.data === true
  } catch { favorited.value = false }
}
async function toggleFavorite() {
  if (!localStorage.getItem('mall_token')) { ElMessage.info('登录后可收藏商品'); router.push('/login'); return }
  if (!product.value?.id) return
  try {
    if (favorited.value) {
      await http.delete(`/favorites/${product.value.id}`)
      favorited.value = false
      ElMessage.success('已取消收藏')
    } else {
      await http.post('/favorites', { productId: product.value.id })
      favorited.value = true
      ElMessage.success('已收藏，可在个人中心查看')
    }
  } catch (error: any) {
    ElMessage.error(error.message || '收藏操作失败')
  }
}
function startEdit() {
  if (!product.value) return
  fillForm(product.value)
  router.push({ path: `/products/${product.value.id}`, query: { edit: '1' } })
}
async function saveProduct() {
  if (!formRef.value || !(await formRef.value.validate().catch(() => false))) return
  saving.value = true
  try {
    const response = await http.post('/products', { ...form, price: Number(form.price), stock: Number(form.stock) }, { params: { id: product.value?.id } })
    product.value = response.data?.data
    if (product.value) fillForm(product.value)
    ElMessage.success('商品信息已更新')
  } catch (error: any) {
    ElMessage.error(error.response?.data?.message || error.message || '商品保存失败')
  } finally { saving.value = false }
}
async function toggleStatus() {
  if (!product.value) return
  try {
    const value = product.value.status === 1 ? 0 : 1
    await http.put(`/products/${product.value.id}/status`, null, { params: { value } })
    product.value.status = value
    ElMessage.success(value === 1 ? '商品已上架' : '商品已下架')
  } catch (error: any) { ElMessage.error(error.response?.data?.message || error.message || '商品状态更新失败') }
}
async function addToCart(goCart = false) {
  if (!canBuy.value || !product.value) return
  if (!localStorage.getItem('mall_token')) { ElMessage.info('登录后即可加入购物车'); router.push('/login'); return }
  try {
    await http.post('/cart', { productId: product.value.id, quantity: quantity.value })
    ElMessage.success('已加入购物车')
    if (goCart) router.push('/cart')
  } catch (error: any) {
    ElMessage.error(error.response?.data?.message || error.message || '加入购物车失败')
  }
}
function askAgent() {
  window.dispatchEvent(new CustomEvent('mall:open-ai', { detail: { prompt: `帮我分析一下这件商品是否适合我：${product.value?.name}` } }))
}

/* ---------------- 商品评价 ---------------- */
type Review = { id: number; rating: number; content: string; nickname: string; appendContent?: string; replyContent?: string; createdAt: string }
type Summary = { total: number; average: number; distribution: { rating: number; total: number }[] }
type InsightTopic = { label: string; mentions: number; quote: string }
type Insight = { summary: string; analyzed: number; pros: InsightTopic[]; cons: InsightTopic[] }
const reviews = ref<Review[]>([])
const reviewSummary = ref<Summary>({ total: 0, average: 0, distribution: [] })
const reviewInsight = ref<Insight | null>(null)
const reviewPage = ref({ page: 1, size: 5, total: 0 })
const reviewPages = computed(() => Math.max(1, Math.ceil(reviewPage.value.total / reviewPage.value.size)))

async function loadReviews(page = 1) {
  if (!product.value) return
  try {
    const response = await http.get(`/products/${product.value.id}/reviews`, { params: { page, size: reviewPage.value.size } })
    const data = response.data?.data
    reviewSummary.value = data?.summary || { total: 0, average: 0, distribution: [] }
    reviews.value = data?.records?.records || []
    reviewPage.value = {
      page: Number(data?.records?.page || 1),
      size: Number(data?.records?.size || 5),
      total: Number(data?.records?.total || 0)
    }
  } catch {
    reviews.value = []
  }
}
async function loadInsight() {
  if (!product.value) return
  try {
    const response = await http.get(`/products/${product.value.id}/review-insight`)
    reviewInsight.value = response.data?.data || null
  } catch {
    // 摘要是增强信息，取不到不影响评价列表展示
    reviewInsight.value = null
  }
}
function stars(value: number) {
  const filled = Math.round(Number(value) || 0)
  return '★★★★★'.slice(0, filled) + '☆☆☆☆☆'.slice(0, 5 - filled)
}
function percent(total: number) {
  return reviewSummary.value.total ? `${Math.round((total / reviewSummary.value.total) * 100)}%` : '0%'
}
function formatTime(value?: string) {
  return value ? value.replace('T', ' ').slice(0, 16) : ''
}

watch(() => route.query.edit, load)
onMounted(async () => { await load(); if (!isManageMode.value) await Promise.all([loadReviews(1), loadInsight()]) })
</script>

<template>
  <div v-loading="loading" class="pdp">
    <div class="shell">
      <nav class="m-crumb">
        <router-link to="/">首页</router-link>
        <span class="sep">/</span>
        <router-link :to="{ name: 'home' }">{{ categoryName }}</router-link>
        <span class="sep">/</span>
        <span>{{ product?.name || '商品详情' }}</span>
        <span class="crumb-right">
          <el-tag v-if="product" size="small" :type="product.status === 1 ? 'success' : 'info'">
            {{ product.status === 1 ? '在售' : '已下架' }}
          </el-tag>
        </span>
      </nav>

      <!-- ============ 买家视图 ============ -->
      <template v-if="product && !isManageMode">
        <div class="pdp-main">
          <section class="gallery">
            <div class="gallery-main">
              <img :src="displayImage" :alt="product.name" @error="handleProductImageError($event, product)" />
            </div>
            <div class="gallery-thumbs">
              <span class="thumb active"><img :src="displayImage" alt="" /></span>
              <span v-for="i in 3" :key="i" class="thumb placeholder"></span>
            </div>
            <p class="gallery-note">图片为演示素材，实际商品以实物为准</p>
          </section>

          <section class="buy-box">
            <div class="buy-head">
              <div class="buy-badges">
                <span class="m-tag m-tag--soft">{{ categoryName }}</span>
                <span class="m-tag">平台审核</span>
                <span class="m-tag m-tag--ai">支持 AI 参数解读</span>
              </div>
              <h1>{{ product.name }}</h1>
              <p class="buy-sub">{{ product.description || '平台精选商品，支持 7 天无理由退换。' }}</p>
            </div>

            <div class="price-panel">
              <div class="price-row">
                <span class="price-label">售价</span>
                <span class="m-price m-price--lg"><span class="symbol">¥</span><span class="int">{{ money(product.price).int }}</span><span class="dec">.{{ money(product.price).dec }}</span></span>
                <span class="price-note">含税 · 全国包邮</span>
              </div>
              <div class="price-meta">
                <span>已售 {{ (product.sales || 0).toLocaleString() }} 件</span>
                <span class="dot">·</span>
                <span :class="{ danger: product.stock <= 5 }">库存 {{ product.stock }} 件</span>
                <span class="dot">·</span>
                <span>{{ product.brand || '平台精选' }}</span>
              </div>
            </div>

            <div class="buy-rows">
              <div class="buy-row">
                <span class="buy-label">配送</span>
                <div class="buy-value">
                  <p><b>全国包邮</b> · 付款后 48 小时内出库，预计 3-5 天送达</p>
                  <small>演示环境不产生真实物流，发货后可在「我的订单」查看状态</small>
                </div>
              </div>
              <div class="buy-row">
                <span class="buy-label">服务</span>
                <div class="buy-value inline">
                  <span class="svc"><el-icon><Goods /></el-icon>正品保障</span>
                  <span class="svc"><el-icon><RefreshLeft /></el-icon>7 天无理由</span>
                  <span class="svc"><el-icon><Van /></el-icon>极速发货</span>
                  <span class="svc"><el-icon><Service /></el-icon>Agent 售后</span>
                </div>
              </div>
              <div class="buy-row">
                <span class="buy-label">数量</span>
                <div class="buy-value qty">
                  <el-input-number v-model="quantity" :min="1" :max="Math.max(1, product.stock)" :disabled="!canBuy" />
                  <span class="qty-tip">单次限购 {{ Math.max(1, product.stock) }} 件</span>
                </div>
              </div>
            </div>

            <div class="buy-actions">
              <button class="m-btn m-btn--lg" :disabled="!canBuy" @click="addToCart(false)">
                <el-icon><ShoppingCart /></el-icon>{{ canBuy ? '加入购物车' : '暂时缺货' }}
              </button>
              <button class="m-btn m-btn--primary m-btn--lg" :disabled="!canBuy" @click="addToCart(true)">
                立即购买<el-icon><ArrowRight /></el-icon>
              </button>
              <button class="m-btn m-btn--ai m-btn--lg" @click="askAgent">问 AI 值不值</button>
            </div>

            <div class="buy-foot">
              <button v-if="!isManageMode" class="link-btn favorite-link" :class="{ active: favorited }" @click="toggleFavorite">
                <el-icon><StarFilled v-if="favorited" /><Star v-else /></el-icon>{{ favorited ? '已收藏' : '收藏商品' }}
              </button>
              <button v-if="isSeller" class="link-btn" @click="startEdit"><el-icon><Edit /></el-icon>进入卖家编辑</button>
              <button class="link-btn" @click="goBack"><el-icon><ArrowLeft /></el-icon>继续逛</button>
            </div>
          </section>
        </div>

        <!-- 详情区 -->
        <section class="pdp-detail">
          <div class="detail-tabs">
            <button :class="{ active: activeTab === 'detail' }" @click="activeTab = 'detail'">商品介绍</button>
            <button :class="{ active: activeTab === 'spec' }" @click="activeTab = 'spec'">规格参数</button>
            <button :class="{ active: activeTab === 'service' }" @click="activeTab = 'service'">售后保障</button>
          </div>

          <div v-if="activeTab === 'detail'" class="detail-pane">
            <p class="detail-text">{{ product.description || '商家暂未填写详细介绍。' }}</p>
            <div class="detail-image"><img :src="displayImage" :alt="product.name" @error="handleProductImageError($event, product)" /></div>
            <p class="detail-tip">页面内容为演示数据，AI 推荐结论请结合参数自行判断。</p>
          </div>

          <div v-else-if="activeTab === 'spec'" class="detail-pane">
            <table class="spec-table">
              <tbody>
                <tr><th>商品名称</th><td>{{ product.name }}</td></tr>
                <tr><th>品牌</th><td>{{ product.brand || '—' }}</td></tr>
                <tr><th>商品分类</th><td>{{ categoryName }}</td></tr>
                <tr><th>销售价格</th><td>¥{{ money(product.price).int }}.{{ money(product.price).dec }}</td></tr>
                <tr><th>当前库存</th><td>{{ product.stock }} 件</td></tr>
                <tr><th>累计销量</th><td>{{ (product.sales || 0).toLocaleString() }} 件</td></tr>
                <tr><th>销售状态</th><td>{{ product.status === 1 ? '在售' : '已下架' }}</td></tr>
              </tbody>
            </table>
          </div>

          <div v-else class="detail-pane service-pane">
            <div class="svc-card"><b>7 天无理由退换</b><p>签收后 7 天内，商品不影响二次销售可申请退换。</p></div>
            <div class="svc-card"><b>售后进度可查</b><p>在「我的订单」提交售后申请，商家审核后在订单内查看结果。</p></div>
            <div class="svc-card"><b>Agent 全程协助</b><p>右下角 AI 导购可查询订单状态、解释售后规则，不替代人工裁决。</p></div>
          </div>
        </section>

        <!-- 商品评价 -->
        <section v-if="!isManageMode" class="pdp-reviews">
          <div class="rv-head">
            <h2>商品评价</h2>
            <div v-if="reviewSummary.total" class="rv-score">
              <b>{{ reviewSummary.average }}</b>
              <span class="rv-stars">{{ stars(reviewSummary.average) }}</span>
              <em>{{ reviewSummary.total }} 条可见评价</em>
            </div>
            <div v-else class="rv-empty">还没有评价，完成订单后可以来说两句</div>
          </div>

          <div v-if="reviewSummary.total" class="rv-body">
            <div class="rv-dist">
              <div v-for="bucket in reviewSummary.distribution" :key="bucket.rating" class="rv-dist-row">
                <span>{{ bucket.rating }} 星</span>
                <div class="rv-bar"><i :style="{ width: percent(bucket.total) }"></i></div>
                <em>{{ bucket.total }}</em>
              </div>
            </div>
            <ul class="rv-list">
              <li v-for="review in reviews" :key="review.id">
                <div class="rv-line">
                  <b>{{ review.nickname }}</b>
                  <span class="rv-stars">{{ stars(review.rating) }}</span>
                  <time>{{ formatTime(review.createdAt) }}</time>
                </div>
                <p>{{ review.content }}</p>
                <div v-if="review.appendContent" class="rv-append">追评：{{ review.appendContent }}</div>
                <div v-if="review.replyContent" class="rv-reply">商家回复：{{ review.replyContent }}</div>
              </li>
            </ul>
          </div>

          <div v-if="reviewInsight && reviewInsight.analyzed" class="rv-insight">
            <p class="rv-insight-text">{{ reviewInsight.summary }}</p>
            <div v-if="reviewInsight.pros.length || reviewInsight.cons.length" class="rv-tags">
              <span v-for="topic in reviewInsight.pros" :key="'pro-' + topic.label" class="rv-tag on" :title="topic.quote">
                {{ topic.label }}<em>{{ topic.mentions }}</em>
              </span>
              <span v-for="topic in reviewInsight.cons" :key="'con-' + topic.label" class="rv-tag off" :title="topic.quote">
                {{ topic.label }}<em>{{ topic.mentions }}</em>
              </span>
            </div>
            <small class="rv-insight-note">按固定关键词从评价原文聚类，数字是命中条数；悬停标签可看原文摘录</small>
          </div>

          <div v-if="reviewPages > 1" class="rv-pager">
            <button :disabled="reviewPage.page <= 1" @click="loadReviews(reviewPage.page - 1)">上一页</button>
            <span>{{ reviewPage.page }} / {{ reviewPages }}</span>
            <button :disabled="reviewPage.page >= reviewPages" @click="loadReviews(reviewPage.page + 1)">下一页</button>
          </div>
        </section>
      </template>

      <!-- ============ 卖家编辑视图 ============ -->
      <template v-else-if="product && isManageMode">
        <section class="edit-card">
          <div class="edit-head">
            <div>
              <span class="m-tag">SELLER CONSOLE</span>
              <h1>编辑商品</h1>
              <p>修改后保存立即生效；上下架状态影响买家侧可见性。</p>
            </div>
            <button class="m-btn m-btn--sm" @click="goBack">退出编辑</button>
          </div>

          <el-form ref="formRef" :model="form" :rules="rules" label-position="top" class="edit-form">
            <el-form-item label="商品名称" prop="name">
              <el-input v-model="form.name" maxlength="128" show-word-limit />
            </el-form-item>
            <div class="form-grid">
              <el-form-item label="商品分类" prop="categoryId">
                <el-select v-model="form.categoryId" style="width: 100%">
                  <el-option v-for="category in categories" :key="category.id" :label="category.name" :value="category.id" />
                </el-select>
              </el-form-item>
              <el-form-item label="品牌" prop="brand">
                <el-input v-model="form.brand" maxlength="64" />
              </el-form-item>
            </div>
            <div class="form-grid">
              <el-form-item label="销售价格" prop="price">
                <el-input-number v-model="form.price" :min="0.01" :precision="2" :step="10" controls-position="right" style="width: 100%" />
              </el-form-item>
              <el-form-item label="库存数量" prop="stock">
                <el-input-number v-model="form.stock" :min="0" :step="1" controls-position="right" style="width: 100%" />
              </el-form-item>
            </div>
            <el-form-item label="主图地址" prop="mainImage">
              <el-input v-model="form.mainImage" maxlength="512" placeholder="可填写图片 URL，留空使用分类默认图" />
            </el-form-item>
            <el-form-item label="商品描述" prop="description">
              <el-input v-model="form.description" type="textarea" :rows="5" maxlength="2000" show-word-limit />
            </el-form-item>
          </el-form>

          <div class="edit-actions">
            <button class="m-btn m-btn--primary" :disabled="saving" @click="saveProduct">{{ saving ? '保存中…' : '保存修改' }}</button>
            <button class="m-btn" @click="toggleStatus">{{ product.status === 1 ? '下架商品' : '立即上架' }}</button>
          </div>
        </section>
      </template>

      <div v-else-if="!loading" class="m-empty">
        <span class="icon">!</span>
        <p>商品不存在或已下架</p>
        <button class="m-btn m-btn--sm" @click="goBack">返回首页</button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.pdp { padding-bottom: 40px; }
.m-crumb .crumb-right { margin-left: auto; }

.pdp-main { display: grid; grid-template-columns: 420px 1fr; gap: 32px; padding: 8px 0 24px; }

/* ---------- 图集 ---------- */
.gallery-main { aspect-ratio: 1 / 1; overflow: hidden; border: 1px solid var(--line); border-radius: var(--radius-l); background: var(--surface); }
.gallery-main img { width: 100%; height: 100%; object-fit: cover; }
.gallery-thumbs { display: flex; gap: 8px; margin-top: 10px; }
.thumb { width: 64px; height: 64px; overflow: hidden; border: 1px solid var(--line); border-radius: var(--radius-m); background: var(--surface-2); }
.thumb img { width: 100%; height: 100%; object-fit: cover; }
.thumb.active { border-color: var(--brand); }
.thumb.placeholder { background: repeating-linear-gradient(45deg, #fafbfc, #fafbfc 6px, #f2f3f5 6px, #f2f3f5 12px); }
.gallery-note { margin-top: 10px; color: var(--ink-4); font-size: 11px; text-align: center; }

/* ---------- 购买区 ---------- */
.buy-box { padding: 24px 26px; border: 1px solid var(--line); border-radius: var(--radius-l); background: var(--surface); }
.buy-badges { display: flex; gap: 6px; }
.buy-head h1 { margin: 10px 0 8px; font-size: 24px; font-weight: 600; line-height: 1.4; letter-spacing: -.01em; }
.buy-sub { color: var(--ink-3); font-size: 13px; line-height: 1.7; }

.price-panel { margin: 18px 0; padding: 16px 18px; border: 1px solid #fbe0dc; border-radius: var(--radius-m); background: linear-gradient(90deg, var(--brand-soft), #fff 78%); }
.price-row { display: flex; align-items: baseline; gap: 12px; }
.price-label { color: var(--ink-3); font-size: 12px; }
.price-note { color: var(--ink-4); font-size: 12px; }
.price-meta { display: flex; align-items: center; gap: 6px; margin-top: 6px; color: var(--ink-4); font-size: 12px; }
.price-meta .dot { color: var(--line-strong); }
.price-meta .danger { color: var(--brand); font-weight: 600; }

.buy-rows { border-top: 1px solid var(--line); }
.buy-row { display: flex; gap: 14px; padding: 13px 0; border-bottom: 1px solid var(--line); }
.buy-label { width: 44px; flex: none; color: var(--ink-4); font-size: 12px; line-height: 22px; }
.buy-value { flex: 1; min-width: 0; }
.buy-value p { color: var(--ink-2); font-size: 13px; line-height: 1.7; }
.buy-value p b { color: var(--ink); }
.buy-value small { display: block; margin-top: 2px; color: var(--ink-4); font-size: 11px; }
.buy-value.inline { display: flex; flex-wrap: wrap; gap: 8px 18px; }
.svc { display: inline-flex; align-items: center; gap: 4px; color: var(--ink-2); font-size: 12px; }
.svc .el-icon { color: var(--brand); font-size: 13px; }
.buy-value.qty { display: flex; align-items: center; gap: 12px; }
.qty-tip { color: var(--ink-4); font-size: 12px; }

.buy-actions { display: flex; gap: 10px; margin-top: 20px; }
.buy-actions .m-btn { flex: 1; }
.favorite-link.active { color: var(--m-red, #d33); }
.buy-foot { display: flex; gap: 18px; margin-top: 14px; }
.link-btn { display: inline-flex; align-items: center; gap: 4px; border: 0; background: none; color: var(--ink-3); font-size: 12px; cursor: pointer; }
.link-btn:hover { color: var(--brand); }

/* ---------- 详情 ---------- */
.pdp-detail { margin-top: 8px; overflow: hidden; border: 1px solid var(--line); border-radius: var(--radius-l); background: var(--surface); }
.detail-tabs { display: flex; border-bottom: 1px solid var(--line); background: var(--surface-2); }
.detail-tabs button { height: 46px; padding: 0 26px; border: 0; border-bottom: 2px solid transparent; background: none; color: var(--ink-2); font-size: 14px; cursor: pointer; }
.detail-tabs button:hover { color: var(--brand); }
.detail-tabs button.active { border-bottom-color: var(--brand); background: var(--surface); color: var(--brand); font-weight: 600; }
.detail-pane { padding: 26px; }
.detail-text { max-width: 780px; color: var(--ink-2); font-size: 14px; line-height: 1.95; }
.detail-image { margin-top: 20px; max-width: 640px; overflow: hidden; border-radius: var(--radius-m); }
.detail-image img { width: 100%; }
.detail-tip { margin-top: 14px; color: var(--ink-4); font-size: 12px; }

.spec-table { width: 100%; max-width: 720px; border-collapse: collapse; font-size: 13px; }
.spec-table th, .spec-table td { padding: 11px 14px; border: 1px solid var(--line); text-align: left; }
.spec-table th { width: 130px; background: var(--surface-2); color: var(--ink-3); font-weight: 500; }

.service-pane { display: grid; grid-template-columns: repeat(3, 1fr); gap: 14px; }
.svc-card { padding: 18px; border: 1px solid var(--line); border-radius: var(--radius-m); background: var(--surface-2); }
.svc-card b { display: block; margin-bottom: 6px; font-size: 14px; }
.svc-card p { color: var(--ink-3); font-size: 12px; line-height: 1.75; }

/* ---------- 编辑 ---------- */
.edit-card { max-width: 760px; margin: 8px auto 0; padding: 28px; border: 1px solid var(--line); border-radius: var(--radius-l); background: var(--surface); }
.edit-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; padding-bottom: 18px; border-bottom: 1px solid var(--line); }
.edit-head h1 { margin: 8px 0 6px; font-size: 22px; font-weight: 600; }
.edit-head p { color: var(--ink-3); font-size: 12px; }
.edit-form { margin-top: 20px; }
.form-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 16px; }
.edit-actions { display: flex; gap: 10px; padding-top: 8px; }

@media (max-width: 980px) {
  .pdp-main { grid-template-columns: 1fr; gap: 20px; }
  .gallery-main { max-width: 420px; margin: 0 auto; }
  .service-pane { grid-template-columns: 1fr; }
}
@media (max-width: 640px) {
  .buy-box { padding: 18px; }
  .buy-actions { flex-wrap: wrap; }
  .buy-actions .m-btn { flex: 1 1 100%; }
  .form-grid { grid-template-columns: 1fr; }
}
.pdp-reviews { margin-top: 18px; border: 1px solid var(--line); border-radius: var(--radius-l); background: var(--surface); padding: 20px 22px; }
.rv-head { display: flex; align-items: baseline; gap: 16px; flex-wrap: wrap; }
.rv-head h2 { margin: 0; font-size: 17px; }
.rv-score { display: flex; align-items: baseline; gap: 8px; }
.rv-score b { font-size: 26px; color: var(--brand); line-height: 1; }
.rv-stars { color: #f2a33c; letter-spacing: 1px; font-size: 13px; }
.rv-score em { font-style: normal; color: var(--ink-4); font-size: 12px; }
.rv-empty { color: var(--ink-4); font-size: 13px; }
.rv-body { display: grid; grid-template-columns: 220px 1fr; gap: 24px; margin-top: 16px; }
.rv-insight { margin-top: 14px; padding: 12px 14px; border: 1px solid var(--line); border-radius: var(--radius-s); background: var(--surface-2); }
.rv-insight-text { margin: 0; font-size: 13px; line-height: 1.7; color: var(--ink-2); }
.rv-tags { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 9px; }
.rv-tag { display: inline-flex; align-items: center; gap: 5px; padding: 3px 9px; border-radius: 10px; font-size: 12px; background: var(--surface); border: 1px solid var(--line); color: var(--ink-2); }
.rv-tag em { font-style: normal; font-size: 11px; color: var(--ink-4); font-variant-numeric: tabular-nums; }
.rv-tag.on { border-color: var(--ok); color: var(--ok); }
.rv-tag.on em { color: var(--ok); }
.rv-tag.off { border-color: var(--warn); color: var(--warn); }
.rv-tag.off em { color: var(--warn); }
.rv-insight-note { display: block; margin-top: 8px; font-size: 11px; color: var(--ink-4); }
.rv-dist-row { display: grid; grid-template-columns: 36px 1fr 28px; align-items: center; gap: 8px; font-size: 12px; color: var(--ink-3); margin-bottom: 7px; }
.rv-bar { height: 6px; border-radius: 3px; background: var(--line); overflow: hidden; }
.rv-bar i { display: block; height: 100%; background: #f2a33c; border-radius: 3px; }
.rv-dist-row em { font-style: normal; text-align: right; color: var(--ink-4); }
.rv-list { list-style: none; margin: 0; padding: 0; }
.rv-list li { padding: 14px 0; border-top: 1px dashed var(--line); }
.rv-list li:first-child { padding-top: 0; border-top: 0; }
.rv-line { display: flex; align-items: center; gap: 10px; }
.rv-line b { font-size: 13px; color: var(--ink); }
.rv-line time { margin-left: auto; font-size: 11px; color: var(--ink-4); }
.rv-list p { margin: 7px 0 0; font-size: 13px; line-height: 1.7; color: var(--ink-2); }
.rv-append, .rv-reply { margin-top: 8px; padding: 7px 10px; border-radius: var(--radius-s); font-size: 12px; line-height: 1.6; }
.rv-append { background: var(--surface-2); color: var(--ink-3); }
.rv-reply { background: var(--brand-soft); color: var(--brand-dark); }
.rv-pager { display: flex; align-items: center; justify-content: center; gap: 14px; margin-top: 16px; font-size: 12px; color: var(--ink-4); }
.rv-pager button { height: 28px; padding: 0 12px; border: 1px solid var(--line-strong); border-radius: var(--radius-pill); background: var(--surface); color: var(--ink-3); font-size: 12px; cursor: pointer; }
.rv-pager button:disabled { opacity: .45; cursor: not-allowed; }
@media (max-width: 900px) { .rv-body { grid-template-columns: 1fr; } }
</style>
