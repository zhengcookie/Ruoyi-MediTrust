import { createApp, ref, h } from 'vue';
import ElementPlus from 'element-plus';
import 'element-plus/dist/index.css';
import Management from '../src/view/Admin/GuidelineManagement.vue';
import Question from '../src/view/Doctor/GuidelineQuestion.vue';
import server from '../src/utils/request';

const role = ref('admin');
server.instance.interceptors.request.use(config => { config.headers['X-Test-Role'] = role.value; return config; });
createApp({ setup() { return () => h('div', [
  h('strong', '仅本地测试：角色可伪造，不是真实认证。'),
  ...['admin', 'doctor', 'patient'].map(value => h('button', { onClick: () => { role.value = value; sessionStorage.setItem('test-role', value); } }, value)),
  h(role.value === 'admin' ? Management : Question, { key: role.value }),
]); } }).use(ElementPlus).mount('#app');
