import { createApp } from 'vue';
import { createPinia } from 'pinia';
import App from './App.vue';
import router from './router';
import { installApiErrorTracking } from './composables/behaviorHooks';
import { vDebounce } from './directives/debounce';
import './styles.css';
import './workspace.css';
import './responsive.css';

installApiErrorTracking();

createApp(App).use(createPinia()).use(router).directive('debounce', vDebounce).mount('#app');
