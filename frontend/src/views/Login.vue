<script setup lang="ts">
import { reactive, ref } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { ArrowRight, Goods, MagicStick, Service } from '@element-plus/icons-vue'
import { useRouter } from 'vue-router'
import http from '../api/http'
import BrandLogo from '../components/BrandLogo.vue'

const router = useRouter()
const mode = ref<'login' | 'register'>('login')
const loading = ref(false)
const role = ref('BUYER')
const roles = [
  { value: 'BUYER', label: '消费者' },
  { value: 'SELLER', label: '商家' },
  { value: 'ADMIN', label: '管理员' }
]
const formRef = ref<FormInstance>()
const form = reactive({ username: 'buyer', password: '123456', nickname: '新用户' })
const rules: FormRules = {
  username: [{ required: true, min: 3, max: 32, message: '请输入 3-32 位用户名', trigger: 'blur' }],
  password: [{ required: true, min: 6, max: 64, message: '请输入 6-64 位密码', trigger: 'blur' }],
  nickname: [{ required: true, max: 64, message: '请输入昵称', trigger: 'blur' }]
}
const demos = [
  { name: 'buyer', label: '消费者' },
  { name: 'seller', label: '商家' },
  { name: 'admin', label: '管理员' }
]

function switchMode() { mode.value = mode.value === 'login' ? 'register' : 'login' }
function pickDemo(name: string) {
  form.username = name
  role.value = name === 'admin' ? 'ADMIN' : name === 'seller' ? 'SELLER' : 'BUYER'
  mode.value = 'login'
}
async function submit() {
  if (!formRef.value || !(await formRef.value.validate().catch(() => false))) return
  loading.value = true
  try {
    const response = await http.post(mode.value === 'login' ? '/auth/login' : '/auth/register', mode.value === 'login' ? { ...form, role: role.value } : form)
    const payload = response.data?.data ?? response.data
    const token = payload?.token
    if (!token) throw new Error(response.data?.message || '登录响应缺少 token')
    localStorage.setItem('mall_token', token)
    localStorage.setItem('mall_role', payload?.user?.role || (mode.value === 'login' ? role.value : 'BUYER'))
    ElMessage.success(mode.value === 'login' ? '登录成功' : '注册成功')
    router.push(payload?.user?.role === 'ADMIN' || payload?.user?.role === 'SELLER' ? '/workspace' : '/')
  } catch (error: any) {
    ElMessage.error(error.response?.data?.message || error.message || '操作失败')
  } finally { loading.value = false }
}
</script>

<template>
  <div class="auth">
    <!-- 品牌侧 -->
    <aside class="auth-brand">
      <router-link to="/" class="brand-line">
        <BrandLogo :size="40" variant="tile" />
        <span><b>智能商城</b><small>LLM AGENT MALL</small></span>
      </router-link>

      <div class="brand-copy">
        <span class="brand-eyebrow">AGENT-POWERED COMMERCE</span>
        <h1>选得明白，<br />买得放心。</h1>
        <p>从发现商品到售后进度，一个会解释理由的 Agent 陪你走完整个链路。</p>
      </div>

      <ul class="brand-points">
        <li><el-icon><MagicStick /></el-icon><div><b>懂场景的推荐</b><small>预算、用途、偏好都能成为筛选条件</small></div></li>
        <li><el-icon><Goods /></el-icon><div><b>可核对的数据</b><small>推荐结论来自真实在售商品与库存</small></div></li>
        <li><el-icon><Service /></el-icon><div><b>闭环的售后</b><small>订单查询与售后进度全程可查</small></div></li>
      </ul>

      <div class="brand-foot">
        <span><b>12,800+</b> 导购对话</span>
        <span><b>98%</b> 售后一次解决</span>
      </div>
    </aside>

    <!-- 表单侧 -->
    <main class="auth-panel">
      <div class="auth-card">
        <header class="auth-head">
          <span class="auth-eyebrow">{{ mode === 'login' ? 'WELCOME BACK' : 'CREATE ACCOUNT' }}</span>
          <h2>{{ mode === 'login' ? '登录智能商城' : '创建你的账户' }}</h2>
          <p>{{ mode === 'login' ? '登录后可加购下单、查看订单与售后进度。' : '注册即开启专属导购体验，可随时切换角色。' }}</p>
        </header>

        <div v-if="mode === 'login'" class="role-switch">
          <button v-for="item in roles" :key="item.value" type="button" :class="{ active: role === item.value }" @click="role = item.value">
            {{ item.label }}
          </button>
        </div>

        <el-form ref="formRef" :model="form" :rules="rules" class="auth-form" @submit.prevent="submit">
          <el-form-item prop="username">
            <el-input v-model="form.username" size="large" placeholder="用户名" autocomplete="username" />
          </el-form-item>
          <el-form-item prop="password">
            <el-input v-model="form.password" size="large" type="password" show-password :placeholder="mode === 'login' ? '密码' : '设置密码（至少 6 位）'" autocomplete="current-password" />
          </el-form-item>
          <el-form-item v-if="mode === 'register'" prop="nickname">
            <el-input v-model="form.nickname" size="large" placeholder="你的昵称" />
          </el-form-item>

          <button class="submit-btn" type="submit" :disabled="loading">
            {{ loading ? '处理中…' : mode === 'login' ? '登录' : '注册并登录' }}
            <el-icon><ArrowRight /></el-icon>
          </button>
        </el-form>

        <div class="auth-switch">
          {{ mode === 'login' ? '还没有账户？' : '已经有账户了？' }}
          <button type="button" @click="switchMode">{{ mode === 'login' ? '立即注册' : '去登录' }}</button>
        </div>

        <div class="demo-box">
          <span class="demo-title">演示账号（点击填入用户名）</span>
          <div class="demo-chips">
            <button v-for="demo in demos" :key="demo.name" type="button" :class="{ active: form.username === demo.name }" @click="pickDemo(demo.name)">
              {{ demo.label }} · {{ demo.name }}
            </button>
          </div>
          <small>密码使用本地种子数据中的演示口令，生产环境请勿使用。</small>
        </div>
      </div>
    </main>
  </div>
</template>

<style scoped>
.auth { display: grid; grid-template-columns: minmax(420px, 44%) 1fr; min-height: 100vh; background: var(--surface); }

/* ---------- 品牌侧 ---------- */
.auth-brand {
  position: relative; display: flex; flex-direction: column; gap: 40px; padding: 44px 52px;
  background: linear-gradient(150deg, #14161b 0%, #1b2030 55%, #222a44 100%); color: #e8eaf3; overflow: hidden;
}
.auth-brand::after {
  content: ""; position: absolute; right: -120px; bottom: -140px; width: 420px; height: 420px;
  border-radius: 50%; background: radial-gradient(circle, rgba(75, 90, 228, .38), transparent 68%);
}
.brand-line { display: flex; align-items: center; gap: 10px; position: relative; z-index: 1; }
.brand-line b { display: block; font-size: 18px; font-weight: 700; }
.brand-line small { display: block; color: #7d86a6; font-size: 9px; letter-spacing: .18em; }

.brand-copy { position: relative; z-index: 1; margin-top: 12px; }
.brand-eyebrow { color: #7f89ad; font-size: 10px; letter-spacing: .2em; }
.brand-copy h1 { margin: 14px 0 16px; font-size: 42px; line-height: 1.25; font-weight: 700; letter-spacing: -.03em; color: #fff; }
.brand-copy p { max-width: 380px; color: #a3aac2; font-size: 14px; line-height: 1.9; }

.brand-points { position: relative; z-index: 1; display: flex; flex-direction: column; gap: 16px; }
.brand-points li { display: flex; align-items: flex-start; gap: 12px; }
.brand-points .el-icon { margin-top: 2px; color: var(--ai); font-size: 17px; }
.brand-points b { display: block; font-size: 14px; color: #fff; }
.brand-points small { color: #8f97b3; font-size: 12px; }

.brand-foot { position: relative; z-index: 1; display: flex; gap: 34px; margin-top: auto; padding-top: 24px; border-top: 1px solid rgba(255, 255, 255, .08); color: #8b93ae; font-size: 12px; }
.brand-foot b { color: #fff; font-size: 16px; margin-right: 4px; }

/* ---------- 表单侧 ---------- */
.auth-panel { display: grid; place-items: center; padding: 40px 24px; background: var(--surface); }
.auth-card { width: 100%; max-width: 380px; }
.auth-eyebrow { color: var(--brand); font-size: 10px; font-weight: 700; letter-spacing: .18em; }
.auth-head h2 { margin: 10px 0 8px; font-size: 26px; font-weight: 700; letter-spacing: -.02em; }
.auth-head p { color: var(--ink-3); font-size: 13px; line-height: 1.7; }

.role-switch { display: grid; grid-template-columns: repeat(3, 1fr); gap: 6px; margin: 22px 0 18px; padding: 4px; border-radius: var(--radius-m); background: var(--surface-2); }
.role-switch button { height: 34px; border: 0; border-radius: var(--radius-s); background: transparent; color: var(--ink-3); font-size: 13px; cursor: pointer; }
.role-switch button:hover { color: var(--ink); }
.role-switch button.active { background: var(--surface); color: var(--brand); font-weight: 600; box-shadow: var(--shadow-s); }

.auth-form { margin-top: 18px; }
.submit-btn {
  display: flex; align-items: center; justify-content: center; gap: 6px;
  width: 100%; height: 46px; margin-top: 6px; border: 0; border-radius: var(--radius-m);
  background: var(--brand); color: #fff; font-size: 15px; font-weight: 600; cursor: pointer;
  transition: background .15s;
}
.submit-btn:hover { background: var(--brand-dark); }
.submit-btn:disabled { opacity: .6; cursor: wait; }

.auth-switch { margin-top: 16px; color: var(--ink-3); font-size: 13px; text-align: center; }
.auth-switch button { border: 0; background: none; color: var(--brand); font-size: 13px; font-weight: 600; cursor: pointer; }

.demo-box { margin-top: 26px; padding: 14px; border: 1px dashed var(--line-strong); border-radius: var(--radius-m); background: var(--surface-2); }
.demo-title { display: block; color: var(--ink-3); font-size: 11px; }
.demo-chips { display: flex; flex-wrap: wrap; gap: 6px; margin: 9px 0 8px; }
.demo-chips button { padding: 5px 9px; border: 1px solid var(--line); border-radius: var(--radius-pill); background: var(--surface); color: var(--ink-2); font-size: 11px; cursor: pointer; }
.demo-chips button:hover { border-color: var(--brand); color: var(--brand); }
.demo-chips button.active { border-color: var(--brand); background: var(--brand-soft); color: var(--brand); font-weight: 600; }
.demo-box small { color: var(--ink-4); font-size: 10px; line-height: 1.6; }

@media (max-width: 960px) {
  .auth { grid-template-columns: 1fr; }
  .auth-brand { display: none; }
  .auth-panel { padding: 36px 20px; }
}
</style>
