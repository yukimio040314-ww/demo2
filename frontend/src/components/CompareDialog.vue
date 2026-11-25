<script setup lang="ts">
import { ref, watch } from 'vue'
import http from '../api/http'

type Brief = { id: number; name: string; brand?: string; price: number; stock?: number }
type Cell = { productId: number; value: string | null; missing: boolean }
type Row = { key: string; unit: string | null; direction: string; diff: boolean; bestProductIds: number[]; values: Cell[] }

const props = defineProps<{ modelValue: boolean; ids: number[] }>()
const emit = defineEmits<{ (e: 'update:modelValue', value: boolean): void; (e: 'remove', id: number): void }>()

const loading = ref(false)
const error = ref('')
const products = ref<Brief[]>([])
const rows = ref<Row[]>([])

async function load() {
  if (!props.ids.length) { products.value = []; rows.value = []; return }
  loading.value = true; error.value = ''
  try {
    const response = await http.get('/products/compare', { params: { ids: props.ids.join(',') } })
    const data = response.data?.data
    products.value = data?.products || []
    rows.value = data?.specs || []
  } catch (exception: any) {
    error.value = exception.message || '对比加载失败'
  } finally {
    loading.value = false
  }
}

watch(() => [props.modelValue, props.ids.join(',')], () => { if (props.modelValue) load() }, { immediate: true })

function cellOf(row: Row, productId: number) { return row.values.find((cell) => cell.productId === productId) }
function isBest(row: Row, productId: number) { return (row.bestProductIds || []).includes(productId) }
function close() { emit('update:modelValue', false) }
</script>

<template>
  <div v-if="modelValue" class="cmp-mask" @click.self="close">
    <div class="cmp-panel">
      <header class="cmp-head">
        <div>
          <h4>商品对比</h4>
          <p>{{ products.length }} 件商品 · 差异项已高亮，最优项按参数方向自动判定</p>
        </div>
        <button class="cmp-close" @click="close">✕</button>
      </header>

      <div v-if="loading" class="cmp-state">正在读取参数…</div>
      <div v-else-if="error" class="cmp-state">{{ error }}</div>
      <div v-else class="cmp-scroll">
        <table class="cmp-table">
          <thead>
            <tr>
              <th class="cmp-key">参数</th>
              <th v-for="item in products" :key="item.id" class="cmp-prod">
                <div class="cmp-prod-name">{{ item.name }}</div>
                <div class="cmp-prod-price">¥{{ item.price }}</div>
                <button class="cmp-remove" @click="emit('remove', item.id)">移除</button>
              </th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in rows" :key="row.key" :class="{ 'is-diff': row.diff }">
              <th class="cmp-key">
                {{ row.key }}<span v-if="row.unit" class="cmp-unit">（{{ row.unit }}）</span>
                <span v-if="row.direction === 'NONE'" class="cmp-nojudge">不判优</span>
              </th>
              <td v-for="item in products" :key="item.id" :class="{ 'is-best': isBest(row, item.id) }">
                <template v-if="cellOf(row, item.id)?.missing">
                  <span class="cmp-missing">暂无数据</span>
                </template>
                <template v-else>
                  {{ cellOf(row, item.id)?.value }}<span v-if="isBest(row, item.id)" class="cmp-best">最优</span>
                </template>
              </td>
            </tr>
            <tr v-if="!rows.length">
              <td :colspan="products.length + 1" class="cmp-state">这几件商品暂时没有可对比的结构化参数。</td>
            </tr>
          </tbody>
        </table>
      </div>

      <footer class="cmp-foot">价格与库存为实时数据；参数未维护时显示"暂无数据"，标记"不判优"的维度不参与优劣判定。</footer>
    </div>
  </div>
</template>

<style scoped>
.cmp-mask { position: fixed; inset: 0; background: rgba(16, 24, 40, .45); display: flex; align-items: center; justify-content: center; z-index: 2000; padding: 24px; }
.cmp-panel { width: min(980px, 100%); max-height: 86vh; background: var(--surface); border-radius: var(--radius-l); box-shadow: var(--shadow-l); display: flex; flex-direction: column; overflow: hidden; }
.cmp-head { display: flex; align-items: flex-start; justify-content: space-between; padding: 18px 22px 12px; border-bottom: 1px solid var(--line); }
.cmp-head h4 { margin: 0; font-size: 16px; color: var(--ink); font-weight: 600; }
.cmp-head p { margin: 4px 0 0; font-size: 12px; color: var(--ink-3); }
.cmp-close { border: 0; background: none; font-size: 16px; color: var(--ink-3); cursor: pointer; }
.cmp-close:hover { color: var(--ink); }
.cmp-scroll { overflow: auto; padding: 0 22px 8px; }
.cmp-table { width: 100%; border-collapse: collapse; font-size: 13px; }
.cmp-table th, .cmp-table td { padding: 10px 12px; text-align: left; border-bottom: 1px solid var(--line); vertical-align: top; }
.cmp-table thead th { position: sticky; top: 0; background: var(--surface); z-index: 1; }
.cmp-key { width: 128px; color: var(--ink-2); font-weight: 500; white-space: nowrap; }
.cmp-unit { color: var(--ink-4); font-weight: 400; }
.cmp-nojudge { margin-left: 6px; font-size: 11px; color: var(--ink-4); border: 1px solid var(--line-strong); border-radius: var(--radius-pill); padding: 0 6px; }
.cmp-prod { min-width: 150px; }
.cmp-prod-name { font-weight: 600; color: var(--ink); line-height: 1.35; }
.cmp-prod-price { margin-top: 3px; font-size: 12px; color: var(--brand); }
.cmp-remove { margin-top: 6px; border: 0; background: none; padding: 0; font-size: 12px; color: var(--ink-3); cursor: pointer; }
.cmp-remove:hover { color: var(--brand); }
.cmp-table tbody tr.is-diff td { background: var(--warn-soft); }
.cmp-table tbody tr.is-diff th { background: var(--warn-soft); }
.cmp-table tbody tr.is-diff td.is-best { background: var(--ok-soft); }
.cmp-best { margin-left: 6px; font-size: 11px; color: var(--ok); border: 1px solid var(--ok); border-radius: var(--radius-pill); padding: 0 6px; }
.cmp-missing { color: var(--ink-4); font-style: italic; }
.cmp-state { padding: 32px; text-align: center; color: var(--ink-3); font-size: 13px; }
.cmp-foot { padding: 10px 22px 16px; font-size: 12px; color: var(--ink-4); border-top: 1px solid var(--line); }
</style>
