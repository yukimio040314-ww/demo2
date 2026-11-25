import { createRouter, createWebHistory } from 'vue-router'

/* 路由全部懒加载：首屏只下载首页与登录页，工作台等重页面进入时才拉取 */
const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', name: 'home', component: () => import('../views/Home.vue') },
    { path: '/login', name: 'login', component: () => import('../views/Login.vue') },
    { path: '/products/:id', name: 'product', component: () => import('../views/ProductDetail.vue') },
    { path: '/cart', name: 'cart', component: () => import('../views/Cart.vue'), meta: { requiresAuth: true } },
    { path: '/orders', name: 'orders', component: () => import('../views/Orders.vue'), meta: { requiresAuth: true } },
    { path: '/profile', name: 'profile', component: () => import('../views/Profile.vue'), meta: { requiresAuth: true } },
    { path: '/workspace', name: 'workspace', component: () => import('../views/RoleDashboard.vue'), meta: { requiresAuth: true } },
    { path: '/coupons', name: 'coupons', component: () => import('../views/Coupons.vue'), meta: { requiresAuth: true } }
  ]
})
router.beforeEach((to) => {
  if (to.meta.requiresAuth && !localStorage.getItem('mall_token')) return { name: 'login', query: { redirect: to.fullPath } }
  if (to.name === 'login' && localStorage.getItem('mall_token')) return { name: 'home' }
})
export default router
