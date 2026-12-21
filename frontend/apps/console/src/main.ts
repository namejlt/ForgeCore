import { createApp } from 'vue'
import { createPinia } from 'pinia'
import { VueQueryPlugin } from '@tanstack/vue-query'
import { Alert, Button, Card, Descriptions, Form, Input, Layout, Menu, Modal, Space, Statistic, Table, Tag } from 'ant-design-vue'
import 'ant-design-vue/dist/reset.css'
import './styles.css'
import App from './App.vue'
import router from './router'
const app = createApp(App)
;[Alert, Button, Card, Descriptions, Form, Input, Layout, Menu, Modal, Space, Statistic, Table, Tag].forEach((component) => app.use(component))
app.use(createPinia()).use(router).use(VueQueryPlugin).mount('#app')
