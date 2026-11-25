import { createApp } from 'vue'
import { createPinia } from 'pinia'
import 'element-plus/dist/index.css'
import './styles/global.css'
import App from './App.vue'
import router from './router'

/* Element Plus 组件由 unplugin-vue-components 按需引入（见 vite.config.ts），这里不再全量注册 */
createApp(App).use(createPinia()).use(router).mount('#app')
