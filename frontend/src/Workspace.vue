<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { ArrowRight, Workflow, LockKeyhole, UserRound, Eye, EyeOff } from '@lucide/vue'
import App from './App.vue'
import * as api from './api'

const user = ref<string|null>(null)
const username = ref('admin')
const password = ref('')
const visible = ref(false)
const pending = ref(true)
const error = ref('')
async function authenticate(action:'check'|'login'|'logout') {
  pending.value = true
  error.value = ''
  try {
    if (action === 'logout') {
      await api.logout()
      user.value = null
      sessionStorage.removeItem('agent-graph.view')
      sessionStorage.removeItem('agent-graph.chat')
    } else {
      user.value = action === 'check' ? await api.session() : await api.login(username.value,password.value)
    }
    password.value = ''
    visible.value = false
  } catch (e) {
    error.value = (e as Error).message
    if (user.value) window.alert(error.value)
  } finally { pending.value = false }
}
function expired() {
  user.value = null
  error.value = '登录已过期，请重新登录'
}
onMounted(() => {
  window.addEventListener('session-expired', expired)
  authenticate('check')
})
onUnmounted(() => window.removeEventListener('session-expired', expired))
</script>

<template>
  <App v-if="user" :user="user" @logout="authenticate('logout')" />
  <section class="login" v-else>
    <form @submit.prevent="authenticate('login')">
      <div class="brand"><span class="logo"><Workflow/></span>Agent Graph</div>
      <h1>登录工作台</h1>
      <p>编排工作流，继续你的对话。</p>
      <label for="username">用户名</label>
      <div class="field"><UserRound/><input id="username" required autocomplete="username" v-model.trim="username"/></div>
      <label for="password">密码</label>
      <div class="field"><LockKeyhole/><input id="password" required autocomplete="current-password"
        :type="visible?'text':'password'" v-model="password" placeholder="请输入密码" autofocus/>
        <button type="button" @click="visible=!visible" :aria-label="visible?'隐藏密码':'显示密码'">
          <EyeOff v-if="visible"/><Eye v-else/>
        </button>
      </div>
      <p v-if="error" role="alert">{{error}}</p>
      <button type="submit" class="primary" :disabled="pending">{{pending?'连接中…':'登录'}}<ArrowRight/></button>
    </form>
  </section>
</template>

<style scoped>
.login { grid-row:1/-1; display:grid; place-items:center; padding:20px;
  background:radial-gradient(circle,#d4e4e6 1px,transparent 1px) 0 0/23px 23px,linear-gradient(130deg,#e7f6f3,#f6f8fc 60%,#eaf0ff) }
form { width:min(400px,100%); padding:38px; border:1px solid var(--line); background:white; border-radius:20px; box-shadow:0 16px 56px #23465812 }
.brand { font-weight:700; font-size:19px; display:flex; align-items:center; gap:10px }
h1 { margin:32px 0 4px; font-size:25px }
p { font-size:14px }
label { display:block; font-size:13px; font-weight:600; margin:20px 0 7px }
.field { display:flex; align-items:center; gap:10px; height:46px; border-radius:9px; border:1px solid #d3dce5; padding-left:13px; color:var(--muted) }
.field:focus-within { border-color:var(--teal); box-shadow:0 0 0 3px var(--soft) }
.field svg { width:17px }
input { border:0; width:0; flex:1; outline:none; color:#243245 }
.primary { margin-top:28px; width:100%; height:45px }
[role=alert] { margin-top:12px; color:#af3845 }
</style>
