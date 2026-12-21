<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ArrowLeft, Cpu, Pencil, Plus, Power, Trash2, X, Zap } from '@lucide/vue'
import * as api from './api'

defineProps<{models:api.ModelProfile[]}>()
const emit = defineEmits<{close:[];updated:[models:api.ModelProfile[]]}>()
const modal = ref<HTMLDialogElement>()
const edit = ref<api.ModelEdit>()
const original = ref<api.ModelProfile>()
const busy = ref(false)
const testing = ref('')
const error = ref('')
const success = ref('')
function clear() { error.value = success.value = '' }
async function perform(action:()=>Promise<void>) {
  if (busy.value) return
  busy.value = true
  clear()
  try { await action() }
  catch (e) { error.value = (e as Error).message }
  finally { busy.value = false; testing.value = '' }
}
async function reload() { emit('updated',await api.models()) }
function draft(item?:api.ModelProfile):api.ModelEdit {
  return {name:item?.name ?? '', modelName:item?.modelName ?? '', baseUrl:item?.baseUrl ?? '',
    apiKey:'', enabled:item?.enabled ?? true, expectedVersion:item?.version}
}
function start(item?:api.ModelProfile) {
  clear()
  original.value = item
  edit.value = draft(item)
}
function back() {
  clear()
  edit.value = undefined
  original.value = undefined
}
function save() {
  perform(async () => {
    const saved = await api.saveModel(edit.value!,original.value?.id)
    back()
    success.value = '已保存「'+saved.name+'」'
    await reload()
  })
}
function toggle(item:api.ModelProfile) {
  if (item.enabled && !window.confirm('停用后，引用此配置的工作流将无法执行，确认停用？')) return
  perform(async () => {
    await api.saveModel({...draft(item),enabled:!item.enabled},item.id)
    await reload()
  })
}
function remove(item:api.ModelProfile) {
  if (!window.confirm('删除「'+item.name+'」及其存储的密钥？此操作不可撤销。')) return
  perform(async () => { await api.deleteModel(item); await reload() })
}
function test(item:api.ModelProfile) {
  if (!window.confirm('向 '+item.baseUrl+' 的 '+item.modelName+' 发送一条测试消息？可能产生模型调用费用。')) return
  perform(async () => {
    testing.value = item.id
    const result = await api.testModel(item.id)
    success.value = item.name+' 连接成功 · '+result.elapsedMs+' ms'
  })
}
onMounted(() => { modal.value?.showModal(); perform(reload) })
</script>

<template>
  <dialog ref="modal" @cancel.prevent="!busy && emit('close')" aria-label="模型管理">
    <div class="head">
      <button v-if="edit" :disabled="busy" @click="back" aria-label="返回模型列表"><ArrowLeft/></button>
      <Cpu v-else/>
      <h2>{{edit?(original?'编辑模型':'新增模型'):'模型管理'}}</h2>
      <button aria-label="关闭" @click="emit('close')" :disabled="busy"><X/></button>
    </div>
    <div class="body">
      <p class="error" v-if="error" role="alert">{{error}}</p>
      <p class="ok" v-if="success" role="status">{{success}}</p>
      <form v-if="edit" @submit.prevent="save" autocomplete="off">
        <fieldset :disabled="busy">
          <div class="pair">
            <label>显示名称<input required maxlength="80" v-model.trim="edit.name" placeholder="例如 工单分析"/></label>
            <label>模型标识<input required maxlength="200" v-model.trim="edit.modelName" placeholder="服务商提供的模型 ID"/></label>
          </div>
          <label>服务地址<input required type="url" maxlength="512" v-model.trim="edit.baseUrl" placeholder="https://api.example.com/v1"/></label>
          <p>填写 OpenAI 兼容 API 根地址，包含版本路径，省略 /chat/completions。</p>
          <p v-if="edit.baseUrl.startsWith('http:')" class="warn">HTTP 会明文传输密钥和消息，仅建议用于本机测试。</p>
          <label>API Key<input type="password" maxlength="4096" autocomplete="new-password"
            v-model="edit.apiKey" :required="!original || original.baseUrl!==edit.baseUrl"
            :placeholder="original && original.baseUrl===edit.baseUrl ? '留空保留原密钥' : '请输入 API Key'"/></label>
          <p>密钥在服务端加密保存。修改服务地址时需重新输入。免鉴权的本地服务可填写 local。</p>
          <label class="check"><input type="checkbox" v-model="edit.enabled"/>启用此模型</label>
          <p v-if="original">修改后，引用此配置的工作流及历史对话从下一次运行开始使用新设置。</p>
        </fieldset>
        <div class="end"><button type="button" :disabled="busy" @click="back">取消</button>
          <button class="primary" :disabled="busy" type="submit">保存模型</button>
        </div>
      </form>
      <template v-else>
        <div class="intro">
          <div><h3>OpenAI 兼容模型</h3><p>每个智能体节点可独立选择模型。</p></div>
          <button class="primary" :disabled="busy" @click="start()"><Plus/>新增模型</button>
        </div>
        <div class="empty" v-if="!models.length && !busy">
          <Cpu/><h3>还没有模型配置</h3><p>添加模型后，即可在智能体节点中使用。未指定时沿用系统默认模型。</p>
        </div>
        <article v-for="item in models" :key="item.id">
          <div class="name-row"><b>{{item.name}}</b><span :class="{on:item.enabled}">{{item.enabled?'已启用':'已停用'}}</span></div>
          <p>{{item.modelName}} · {{item.baseUrl}}</p>
          <div class="tools-row">
            <button @click="test(item)" :disabled="busy||!item.enabled"><Zap/>{{testing===item.id?'测试中…':'测试连接'}}</button>
            <button @click="start(item)" :disabled="busy"><Pencil/>编辑</button>
            <button @click="toggle(item)" :disabled="busy"><Power/>{{item.enabled?'停用':'启用'}}</button>
            <button @click="remove(item)" :disabled="busy"><Trash2/>删除</button>
          </div>
        </article>
      </template>
    </div>
  </dialog>
</template>

<style scoped>
dialog { width:min(620px,95vw); max-height:88dvh; color:inherit; padding:0; border:0; border-radius:16px; box-shadow:0 20px 70px #13253933 }
dialog::backdrop { background:#11263e52; backdrop-filter:blur(2px) }
.head,.intro,.name-row,.tools-row,.end,.check { display:flex; align-items:center; gap:9px }
.head { position:sticky; top:0; border-bottom:1px solid var(--line); padding:14px 20px; background:white }
.head>svg,.empty svg { color:var(--teal); width:21px }
.head button:last-child,.tools-row button:last-child { margin-left:auto }
.body { padding:22px; overflow-wrap:anywhere }
.intro { justify-content:space-between }
h3 { font-size:15px }
p { line-height:1.75; margin-top:5px; font-size:13px }
.error,.ok { margin:0 0 16px; background:#fff1ef; padding:10px 14px; color:#a6342b; border-radius:8px }
.ok,.on { color:var(--teal); background:var(--soft) }
.warn { color:#a35400 }
.empty { padding:40px 8px 28px; text-align:center }
.empty h3 { justify-content:center; margin-top:8px }
article { margin-top:14px; padding:16px; border:1px solid var(--line); border-radius:12px }
span { padding:2px 7px; font-size:12px; border-radius:6px; color:var(--muted); background:#edf1f6; white-space:nowrap }
.tools-row { margin:10px -6px -6px; gap:2px; flex-wrap:wrap }
.tools-row button { padding:7px; gap:5px; font-size:13px }
.tools-row button:first-child { color:var(--teal) }
.tools-row button:last-child { color:#b63d4c }
fieldset { min-width:0; border:none; padding:0; margin:0 }
.pair { display:grid; grid-template-columns:1fr 1fr; gap:14px }
label { display:block; font-size:13px; font-weight:600; margin-top:17px }
.pair label { margin:0 }
input:not([type=checkbox]) { display:block; margin-top:7px; padding:10px; width:100%; border-radius:8px; border:1px solid #cdd8df; font-weight:400 }
.check { display:flex; accent-color:var(--teal) }
.end { margin-top:20px; justify-content:end }
@media(max-width:540px) { .pair { grid-template-columns:1fr } .body { padding:16px } }
</style>
