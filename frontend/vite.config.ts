import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import Components from 'unplugin-vue-components/vite'
import { ElementPlusResolver } from 'unplugin-vue-components/resolvers'

export default defineConfig({
  plugins: [
    vue(),
    // 按需注册模板里用到的 Element Plus 组件。样式仍由 main.ts 全量引入，
    // 避免 JS API（ElMessage 等）漏样式，只裁掉没用到组件的 JS。
    Components({ resolvers: [ElementPlusResolver({ importStyle: false })] })
  ],
  server: { port: 5173, proxy: { '/api': 'http://localhost:8084' } },
  build: {
    rollupOptions: {
      output: {
        // 第三方库单独成块：业务代码更新时这部分 hash 不变，可长期命中浏览器缓存
        manualChunks: {
          vendor: ['vue', 'vue-router', 'pinia', 'axios']
        }
      }
    }
  }
})
