import { createApp } from 'vue'
import { createPinia } from 'pinia'
import './styles/tokens.css'
import App from './App.vue'
import router from './router'
import { setUnauthorizedHandler } from './utils/request'

setUnauthorizedHandler((redirect) => {
  void router.push({ path: '/login', query: { redirect } })
})

const app = createApp(App)
app.use(createPinia())
app.use(router)
app.mount('#app')
