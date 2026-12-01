<!-- 文件说明：邮箱登录注册及身份验证页面组件，组织页面展示及相关交互。 -->
<script setup lang="ts">
import { computed, ref } from 'vue';
import { useRouter, useRoute } from 'vue-router';
import { request } from '../api/client';
import { backend } from '../api/backend';
import { useAppStore } from '../stores/app';
import { useLoad } from '../composables/useLoad';
import AppIcon from '../components/AppIcon.vue';
import { roleHome, allowedRolePath } from '../domain/auth';

const app = useAppStore();
const router = useRouter();
const route = useRoute();
const { status, error, run } = useLoad();
const registering = ref(false);
const email = ref('');
const code = ref('');
const acceptedTerms = ref(false);
const forgot = ref(false);
const sent = ref('');
const showTerms = ref(false);
const settingPassword = computed(() => registering.value || forgot.value);
async function sendCode() {
  if (!email.value.trim()) {
    error.value = '请输入邮箱';
    return;
  }
  const result = await run(() =>
    request('/auth/email/code', {
      method: 'POST',
      body: { email: email.value, purpose: forgot.value ? 'RESET' : 'REGISTER' },
    }),
  );
  if (result) sent.value = '请求已受理，请查看邮箱。';
}

const displayName = ref('');
const password = ref('');
const confirmPassword = ref('');
const reveal = ref(false);
const busy = computed(() => status.value === 'loading');
function changeTab(value: boolean) {
  registering.value = value;
  forgot.value = false;
  code.value = '';
  sent.value = '';
  password.value = '';
  confirmPassword.value = '';
  error.value = '';
}
async function submit() {
  if (busy.value) return;
  error.value = '';
  if (new TextEncoder().encode(password.value).length > 72) {
    error.value = '密码长度不能超过72字节';
    return;
  }
  if (settingPassword.value && (!/[a-zA-Z]/.test(password.value) || !/\d/.test(password.value))) {
    error.value = '密码必须同时包含字母和数字';
    return;
  }
  if (settingPassword.value && password.value !== confirmPassword.value) {
    error.value = '两次输入的密码不一致';
    return;
  }
  if (forgot.value) {
    const complete = await run(async () => {
      await request('/auth/password/reset', {
        method: 'POST',
        body: {
          email: email.value,
          code: code.value,
          password: password.value,
          confirmPassword: confirmPassword.value,
        },
      });
      return true;
    });
    if (complete) {
      changeTab(false);
      sent.value = '密码已重置，请使用新密码登录。';
    }
    return;
  }
  const user = await run(() =>
    registering.value
      ? backend.register(
          email.value,
          password.value,
          displayName.value,
          code.value,
          confirmPassword.value,
          acceptedTerms.value,
        )
      : backend.login(email.value, password.value),
  );
  if (!user) return;
  password.value = '';
  confirmPassword.value = '';
  app.setMode('live');
  app.user = user;
  app.sessionChecked = true;
  const target = route.query.redirect;
  const redirect =
    typeof target === 'string' &&
    /^\/(?!\/)/.test(target) &&
    !target.includes('\\') &&
    !target.startsWith('/login') &&
    allowedRolePath(user, target.split('?')[0]!)
      ? target
      : roleHome(user);
  await router.replace(redirect);
}
function demo() {
  app.setMode('demo');
  router.push('/dashboard');
}
</script>

<template>
  <main id="main-content" class="auth-page">
    <a class="auth-brand" href="/login">
      <span class="auth-brand-icon"><AppIcon name="sparkles" :size="22" /></span>
      <span class="auth-brand-text">研途<em>AI</em>导学</span>
      <span class="brand-caption">陪你，向理想生长</span>
    </a>

    <div class="auth-intro">
      <p>研途 · 考研 AI 导学</p>
      <h2>备考有方向，<br />学习有节奏。</h2>
      <span>从学习规划到练习复盘，<br />认真走好今天的每一步。</span>
    </div>

    <section class="auth-card" :class="{ 'role-login': !registering }" aria-labelledby="auth-title">
      <div class="auth-emblem"><AppIcon name="sparkles" :size="26" /></div>

      <h1 id="auth-title">
        {{ forgot ? '重置密码' : registering ? '开启你的研途' : '欢迎回到研途' }}
      </h1>
      <p class="auth-subtitle">
        {{ registering ? '种下一个目标，让未来慢慢发芽。' : '欢迎回来，继续向心中的理想靠近。' }}
      </p>
      <div class="auth-tabs" role="group" aria-label="登录或注册">
        <button
          type="button"
          :class="{ active: !registering }"
          :aria-pressed="!registering"
          :disabled="busy"
          @click="changeTab(false)"
        >
          登录
        </button>
        <button
          type="button"
          :class="{ active: registering }"
          :aria-pressed="registering"
          :disabled="busy"
          @click="changeTab(true)"
        >
          注册
        </button>
      </div>
      <form class="auth-form" :aria-busy="busy" @submit.prevent="submit">
        <label v-if="registering" class="auth-field" for="display-name"
          >昵称<input
            id="display-name"
            v-model="displayName"
            autocomplete="nickname"
            placeholder="我们该怎么称呼你"
            maxlength="32"
            required
            :disabled="busy"
        /></label>
        <label class="auth-field" for="email"
          >邮箱<input
            id="email"
            v-model="email"
            type="email"
            autocomplete="username"
            autocapitalize="none"
            spellcheck="false"
            placeholder="请输入注册邮箱"
            maxlength="254"
            required
            :disabled="busy"
        /></label>
        <label v-if="settingPassword" class="auth-field" for="email-code">
          邮箱验证码
          <span class="password-wrap">
            <input
              id="email-code"
              v-model="code"
              inputmode="numeric"
              autocomplete="one-time-code"
              pattern="[0-9]{6}"
              maxlength="6"
              required
            />
            <button type="button" :disabled="busy" @click="sendCode">获取验证码</button>
          </span>
        </label>
        <label class="auth-field" for="password"
          >密码<span class="password-wrap"
            ><input
              id="password"
              aria-label="密码"
              v-model="password"
              :type="reveal ? 'text' : 'password'"
              :autocomplete="settingPassword ? 'new-password' : 'current-password'"
              :placeholder="settingPassword ? '至少8位，包含字母和数字' : '请输入你的密码'"
              minlength="8"
              maxlength="72"
              required
              :disabled="busy"
            /><button
              type="button"
              :aria-label="reveal ? '隐藏密码' : '显示密码'"
              :aria-pressed="reveal"
              @click="reveal = !reveal"
            >
              {{ reveal ? '隐藏' : '显示' }}
            </button></span
          ></label
        >
        <label v-if="settingPassword" class="auth-field" for="confirm-password"
          >确认密码<input
            id="confirm-password"
            v-model="confirmPassword"
            :type="reveal ? 'text' : 'password'"
            autocomplete="new-password"
            placeholder="请再次输入密码"
            minlength="8"
            maxlength="72"
            required
            :disabled="busy"
        /></label>
        <div v-if="registering">
          <label
            ><input v-model="acceptedTerms" type="checkbox" required />
            我已阅读并同意用户协议</label
          >
          <button type="button" class="auth-demo" @click="showTerms = !showTerms">查看协议</button>
          <p v-if="showTerms" class="muted">
            请使用本人可控制的邮箱，保管账号和验证码。邮箱用于账号验证和找回。请勿利用平台侵害他人权益。
          </p>
        </div>
        <button
          v-if="!settingPassword"
          type="button"
          class="auth-demo"
          :disabled="busy"
          @click="
            changeTab(false);
            forgot = true;
          "
        >
          忘记密码
        </button>
        <p v-if="sent" role="status" class="muted">{{ sent }}</p>
        <p v-if="error" class="auth-error" role="alert">{{ error }}</p>
        <button class="auth-submit" :disabled="busy" type="submit">
          <span>{{
            busy
              ? '正在为你准备…'
              : forgot
                ? '重置密码'
                : registering
                  ? '注册并开启学习'
                  : '登录学习空间'
          }}</span
          ><span v-if="busy" class="auth-spinner" aria-hidden="true"></span>
        </button>
      </form>

      <button type="button" class="auth-demo" :disabled="busy" @click="demo">先逛逛学习空间</button>
    </section>

    <footer class="auth-footer">
      <span class="auth-footer-dot"></span>不必光芒万丈，只要一直向前。
    </footer>
  </main>
</template>

<style scoped>
.auth-page {
  min-height: 100svh;
  max-width: none;
  padding: 110px max(32px, calc((100vw - 1080px) / 2)) 80px;
  display: flex;
  flex-direction: row;
  align-items: center;
  justify-content: space-between;
  gap: 64px;
  background: linear-gradient(120deg, #eaf5f2, #f5f8fb 62%);
  position: relative;
}
.auth-brand {
  position: absolute;
  top: 32px;
  left: 40px;
  display: flex;
  gap: 12px;
  align-items: center;
}
.auth-brand-icon {
  display: grid;
  place-items: center;
  width: 40px;
  height: 40px;
  border-radius: 13px;
  color: #fff;
  background: #4c9caa;
}
.auth-brand-text {
  font-size: 20px;
  font-weight: 700;
}
.auth-brand-text em {
  font-style: normal;
  color: #347e8c;
  margin: 0 4px;
}
.brand-caption {
  color: #718392;
  font-size: 13px;
  margin-left: 12px;
}
.auth-intro {
  flex: 1;
}
.auth-intro p {
  color: #347e8c;
  font-size: 14px;
  letter-spacing: 2px;
}
.auth-intro h2 {
  font-size: clamp(32px, 3.5vw, 48px);
  line-height: 1.5;
  margin: 20px 0;
  letter-spacing: -1px;
}
.auth-intro span {
  color: #718392;
  font-size: 16px;
  line-height: 2;
}
.auth-card {
  width: 420px;
  flex: 0 0 420px;
  max-width: 100%;
  padding: 36px;
  background: #fff;
  border: 1px solid #e8eef3;
  border-radius: 20px;
  box-shadow: 0 12px 40px rgb(37 68 88 / 5%);
  text-align: center;
}
.auth-emblem {
  color: #4c9caa;
  margin-bottom: 16px;
}
.auth-card h1 {
  font-size: 24px;
}
.auth-subtitle {
  font-size: 14px;
  color: #718392;
  margin-top: 8px;
}
.auth-tabs {
  display: flex;
  padding: 4px;
  background: #f3f6f8;
  border-radius: 10px;
  margin: 24px 0;
}
.auth-tabs button {
  flex: 1;
  padding: 10px;
  border-radius: 8px;
  background: transparent;
  color: #718392;
  font-size: 14px;
}
.auth-tabs button.active {
  background: #fff;
  color: #347e8c;
  font-weight: 600;
  box-shadow: 0 2px 6px rgb(37 68 88 / 4%);
}
.auth-form {
  display: grid;
  gap: 16px;
  text-align: left;
}
.auth-field {
  display: grid;
  gap: 8px;
  font-size: 14px;
}
.auth-field input {
  width: 100%;
  min-width: 0;
  height: 46px;
  padding: 0 12px;
  background: #fbfcfd;
  border: 1px solid #e4ebef;
  border-radius: 10px;
  font-size: 14px;
  color: #243447;
}
.auth-field input:focus {
  outline: 2px solid #b9dbe0;
  outline-offset: 1px;
}
.password-wrap {
  position: relative;
}
.password-wrap input {
  padding-right: 90px;
}
.password-wrap button {
  position: absolute;
  right: 10px;
  top: 0;
  height: 46px;
  color: #347e8c;
  font-size: 13px;
  background: transparent;
}
.auth-submit {
  display: flex;
  justify-content: center;
  align-items: center;
  gap: 12px;
  min-height: 46px;
  background: #4c9caa;
  color: #fff;
  font-size: 15px;
  font-weight: 600;
  border-radius: 10px;
}
.auth-submit:hover:not(:disabled) {
  background: #347e8c;
}
.auth-demo {
  color: #347e8c;
  background: transparent;
  padding: 8px 0;
  font-size: 14px;
}
.auth-card > .auth-demo {
  margin-top: 20px;
  width: 100%;
  border-top: 1px solid #e8eef3;
  padding-top: 20px;
}
.auth-error {
  padding: 10px 12px;
  border-radius: 8px;
  color: #b91c1c;
  background: #fff1f2;
  font-size: 14px;
}
.auth-footer {
  position: absolute;
  bottom: 28px;
  left: 40px;
  color: #718392;
  font-size: 13px;
}
.auth-spinner {
  width: 16px;
  height: 16px;
  border: 2px solid #ffffff60;
  border-top-color: #fff;
  border-radius: 50%;
  animation: auth-spin 0.8s linear infinite;
}
@keyframes auth-spin {
  to {
    transform: rotate(360deg);
  }
}
@media (max-width: 820px) {
  .auth-page {
    justify-content: center;
    padding: 110px 20px 72px;
  }
  .auth-intro,
  .brand-caption {
    display: none;
  }
  .auth-brand {
    top: 28px;
    left: 24px;
  }
  .auth-card {
    flex-basis: 420px;
    padding: 28px;
  }
  .auth-footer {
    left: 24px;
  }
}
@media (prefers-reduced-motion: reduce) {
  .auth-spinner {
    animation: none;
  }
}
</style>
