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
  const result = (await run(() =>
    request('/auth/email/code', {
      method: 'POST',
      body: { email: email.value, purpose: forgot.value ? 'RESET' : 'REGISTER' },
    }),
  )) as { accepted?: boolean; message?: string } | undefined;
  if (result) sent.value = result.message || '验证码已发送，请查收邮箱。';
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
</script>

<template>
  <main id="main-content" class="auth-page">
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
  padding: 32px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 64px;
  position: relative;
  overflow: hidden;
}
/* 独立背景层：用于在鼠标切换卡片/背景时做轻微缩放交互 */
.auth-page::before {
  content: '';
  position: absolute;
  inset: 0;
  background:
    linear-gradient(135deg, rgba(74, 68, 58, 0.3) 0%, rgba(51, 48, 43, 0.22) 100%),
    url('/images/library-login-bg.jpg') center / cover no-repeat;
  transform: scale(1.03);
  transition: transform 0.7s cubic-bezier(0.22, 0.61, 0.36, 1);
  z-index: 0;
}
/* 指针悬停在登录卡片上时，背景轻微缩回默认比例；移到背景区域时再缓缓放大 */
.auth-page:has(.auth-card:hover)::before {
  transform: scale(1);
}
.auth-card {
  width: 420px;
  flex: 0 0 420px;
  max-width: 100%;
  padding: 36px;
  background: rgba(255, 250, 242, 0.92);
  backdrop-filter: blur(16px);
  -webkit-backdrop-filter: blur(16px);
  border: 1px solid rgba(255, 255, 255, 0.6);
  border-radius: 22px;
  box-shadow: 0 24px 60px rgba(56, 51, 44, 0.28);
  text-align: center;
  position: relative;
  z-index: 1;
}
.auth-emblem {
  color: #976244;
  margin-bottom: 16px;
}
.auth-card h1 {
  font-size: 24px;
  color: #272522;
}
.auth-subtitle {
  font-size: 14px;
  color: #8a7a66;
  margin-top: 8px;
}
.auth-tabs {
  display: flex;
  padding: 4px;
  background: #efe5d6;
  border-radius: 10px;
  margin: 24px 0;
}
.auth-tabs button {
  flex: 1;
  padding: 10px;
  border-radius: 8px;
  background: transparent;
  color: #8a7a66;
  font-size: 14px;
}
.auth-tabs button.active {
  background: #fffdf9;
  color: #6c6254;
  font-weight: 600;
  box-shadow: 0 2px 6px rgba(56, 51, 44, 0.1);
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
  background: #f8f1e6;
  border: 1px solid #e6d8c4;
  border-radius: 10px;
  font-size: 14px;
  color: #2d2a25;
}
.auth-field input:focus {
  outline: 2px solid #c8d9d4;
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
  color: #6c6254;
  font-size: 13px;
  background: transparent;
}
.auth-submit {
  display: flex;
  justify-content: center;
  align-items: center;
  gap: 12px;
  min-height: 46px;
  background: #976244;
  color: #fff;
  font-size: 15px;
  font-weight: 600;
  border-radius: 10px;
  box-shadow: 0 8px 20px rgba(151, 98, 68, 0.28);
}
.auth-submit:hover:not(:disabled) {
  background: #675e51;
}
.auth-demo {
  color: #6c6254;
  background: transparent;
  padding: 8px 0;
  font-size: 14px;
}
.auth-card > .auth-demo {
  margin-top: 20px;
  width: 100%;
  border-top: 1px solid #ecdfcb;
  padding-top: 20px;
}
.auth-error {
  display: flex;
  align-items: flex-start;
  gap: 9px;
  padding: 11px 14px;
  border-radius: 14px;
  border: 1px solid #f0d3c8;
  background: #fdf2ed;
  color: #a8452f;
  font-size: 13px;
  line-height: 1.7;
  text-align: left;
  animation: errIn 0.28s cubic-bezier(0.22, 0.68, 0.32, 1) both;
}
.auth-error::before {
  content: '!';
  flex: 0 0 auto;
  width: 18px;
  height: 18px;
  border-radius: 50%;
  background: #d97456;
  color: #fff;
  font-size: 12px;
  font-weight: 700;
  display: grid;
  place-items: center;
  margin-top: 2px;
}
@keyframes errIn {
  from { opacity: 0; transform: translateY(-4px); }
  to { opacity: 1; transform: none; }
}
.auth-footer {
  position: absolute;
  bottom: 28px;
  left: 50%;
  transform: translateX(-50%);
  z-index: 1;
  color: rgba(255, 248, 236, 0.9);
  font-size: 13px;
  text-shadow: 0 1px 4px rgb(45 41 35 / 45%);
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
    padding: 24px 16px 72px;
  }
  .auth-card {
    flex-basis: 420px;
    padding: 28px;
  }
}
@media (prefers-reduced-motion: reduce) {
  .auth-spinner {
    animation: none;
  }
  .auth-page::before {
    transition: none;
    transform: scale(1);
  }
}
</style>
