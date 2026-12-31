import { createApp } from 'vue'
import { createPinia } from 'pinia'
import App from './App.vue'
import router from './router'
import { useAppearanceStore } from '@/stores/appearance'
import '@/styles/theme.css'
import '@/styles/base.css'
import '@/styles/components.css'
import '@/styles/utilities.css'
import '@/styles/accessibility.css'
import '@/styles/liquid.css'
import '@/styles/theme-transition.css'
import { installLiquidGlass } from '@/lib/liquidGlass'

const app = createApp(App)
app.use(createPinia())
useAppearanceStore()
app.use(router)
app.mount('#app')

const stopLiquidGlass = installLiquidGlass(document.getElementById('app')!)
if (import.meta.hot) import.meta.hot.dispose(stopLiquidGlass)
