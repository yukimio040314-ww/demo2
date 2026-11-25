<script setup lang="ts">
/**
 * 品牌标识：Spark Bag（会精选的购物袋）
 * - 梯形袋身：比矩形更接近真实纸袋的形态
 * - 弧线提手：整条留白弧线，避免与袋身顶部粘连
 * - 四角星芒：镂空在袋身中央，代表 AI 从海量商品里"挑出"这一件
 * variant="tile"  红底圆角块 + 白色袋身（用于页头、页脚、登录页）
 * variant="plain" 透明底红色线性标识（用于深色背景、印刷、单色场景）
 */
withDefaults(defineProps<{ size?: number; variant?: 'tile' | 'plain' }>(), { size: 42, variant: 'tile' })

const uid = 'brandGrad' + Math.random().toString(36).slice(2, 8)

/* 袋身：上宽 20 → 下宽 17.2，底部两角 2.6 圆角 */
const body = 'M15.1 20 H32.9 Q34.4 20 34.3 21.5 L33 36.2 A2.8 2.8 0 0 1 30.2 38.7 H17.8 A2.8 2.8 0 0 1 15 36.2 L13.7 21.5 Q13.6 20 15.1 20 Z'
/* 提手：单条三次贝塞尔弧，顶点略高于袋口 */
const handle = 'M16.6 20.5 C16.6 10.4 31.4 10.4 31.4 20.5'
/* 星芒：四尖星，中心落在袋身视觉中心 */
const spark = 'M24 25 C24.75 27.5 25.45 28.2 27.9 29.2 C25.45 30.2 24.75 30.9 24 33.4 C23.25 30.9 22.55 30.2 20.1 29.2 C22.55 28.2 23.25 27.5 24 25 Z'
</script>

<template>
  <svg
    :width="size"
    :height="size"
    viewBox="0 0 48 48"
    fill="none"
    xmlns="http://www.w3.org/2000/svg"
    role="img"
    aria-label="智能商城"
    class="brand-logo"
  >
    <template v-if="variant === 'tile'">
      <defs>
        <linearGradient :id="uid" x1="9" y1="5" x2="39" y2="44" gradientUnits="userSpaceOnUse">
          <stop stop-color="#F04A3F" />
          <stop offset="1" stop-color="#C01C1C" />
        </linearGradient>
      </defs>
      <rect x="1" y="1" width="46" height="46" rx="14" :fill="`url(#${uid})`" />
      <path :d="body" fill="#fff" />
      <path :d="handle" stroke="#fff" stroke-width="2.5" stroke-linecap="round" />
      <path :d="spark" :fill="`url(#${uid})`" />
    </template>

    <template v-else>
      <path :d="body" fill="none" stroke="#D92B2B" stroke-width="2.6" stroke-linejoin="round" />
      <path :d="handle" stroke="#D92B2B" stroke-width="2.6" stroke-linecap="round" />
      <path :d="spark" fill="#D92B2B" />
    </template>
  </svg>
</template>

<style scoped>
.brand-logo { display: block; flex: none; }
</style>
