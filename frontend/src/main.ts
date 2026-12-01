/**
 * 文件说明：前端启动入口，创建 Vue 应用并注册 Pinia、路由和全局样式。
 */
import { createApp } from 'vue';
import { createPinia } from 'pinia';
import App from './App.vue';
import router from './router';
import './styles.css';
import './workspace.css';

createApp(App).use(createPinia()).use(router).mount('#app');
