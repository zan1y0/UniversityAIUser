<script setup lang="ts">
import { ref } from 'vue';
import { useRouter } from 'vue-router';
import { request, clearCsrf } from '../api/client';
import { useLoad } from '../composables/useLoad';
import { useAppStore } from '../stores/app';

const router = useRouter();
const app = useAppStore();
const { error, run, status } = useLoad();
const { error: pwdError, run: runPwd, status: pwdStatus } = useLoad();
const email = ref('');
const emailPassword = ref('');
const code = ref('');
const sent = ref(false);
const currentPassword = ref('');
const newPassword = ref('');
const confirmPassword = ref('');
async function send() {
  sent.value = Boolean(await run(() => request('/auth/email/change-code', {
    method: 'POST', body: { email: email.value, currentPassword: emailPassword.value },
  })));
}
async function change() {
  const done = await run(async () => {
    await request('/auth/email/change', { method: 'POST', body: {
      email: email.value, currentPassword: emailPassword.value, code: code.value,
    } });
    return true;
  });
  if (done) {
    clearCsrf();
    app.clearSession();
    app.notify('邮箱已更新，请重新登录');
    await router.replace('/login');
  }
}
async function changePassword() {
  if (pwdStatus.value === 'loading') return;
  if (!currentPassword.value) {
    pwdError.value = '请输入当前密码';
    return;
  }
  if (new TextEncoder().encode(newPassword.value).length > 72) {
    pwdError.value = '密码长度不能超过72字节';
    return;
  }
  if (newPassword.value.length < 8 || !/[a-zA-Z]/.test(newPassword.value) || !/\d/.test(newPassword.value)) {
    pwdError.value = '密码至少8位，且同时包含字母和数字';
    return;
  }
  if (newPassword.value !== confirmPassword.value) {
    pwdError.value = '两次输入的密码不一致';
    return;
  }
  if (newPassword.value === currentPassword.value) {
    pwdError.value = '新密码不能与当前密码相同';
    return;
  }
  const done = await runPwd(async () => {
    await request('/auth/password/change', { method: 'POST', body: {
      currentPassword: currentPassword.value, password: newPassword.value, confirmPassword: confirmPassword.value,
    } });
    return true;
  });
  if (done) {
    clearCsrf();
    app.clearSession();
    app.notify('密码已修改，请使用新密码重新登录');
    await router.replace('/login');
  }
}
</script>

<template>
  <section class="identity-card">
    <h1>更换绑定邮箱</h1>
    <p>当前邮箱 {{ app.user?.email }}</p>
    <form @submit.prevent="change">
      <label>新邮箱<input v-model="email" type="email" required /></label>
      <label>当前密码<input v-model="emailPassword" type="password" autocomplete="current-password" required /></label>
      <button class="btn" type="button" :disabled="!email || !emailPassword || status === 'loading'" @click="send">获取验证码</button>
      <p v-if="sent" role="status">请查看新邮箱。</p>
      <label>邮箱验证码<input v-model="code" inputmode="numeric" pattern="[0-9]{6}" maxlength="6" required /></label>
      <p v-if="error" role="alert">{{ error }}</p>
      <button class="btn primary" :disabled="status === 'loading'">确认更换</button>
    </form>
  </section>
  <section class="identity-card">
    <h1>修改密码</h1>
    <p>修改成功后，当前及所有设备上的登录状态都会失效，请使用新密码重新登录。</p>
    <form @submit.prevent="changePassword">
      <label>当前密码<input v-model="currentPassword" type="password" autocomplete="current-password" required /></label>
      <label>新密码<input v-model="newPassword" type="password" autocomplete="new-password" placeholder="至少8位，包含字母和数字" minlength="8" maxlength="72" required /></label>
      <label>确认新密码<input v-model="confirmPassword" type="password" autocomplete="new-password" placeholder="请再次输入新密码" minlength="8" maxlength="72" required /></label>
      <p v-if="pwdError" role="alert">{{ pwdError }}</p>
      <button class="btn primary" :disabled="pwdStatus === 'loading'">修改密码</button>
    </form>
  </section>
</template>