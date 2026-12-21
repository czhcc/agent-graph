<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ArrowLeft, Bot, Cpu, Pencil, Plus, Power, Trash2, X } from '@lucide/vue'
import * as api from './api'
import ToolPicker from './ToolPicker.vue'
import SkillPicker from './SkillPicker.vue'

const props=defineProps<{
  agents:api.AgentProfile[]; models:api.ModelProfile[]; servers:api.McpServer[]; skills:api.Skill[]
  mode:string; editId?:string; seed?:api.AgentConfig
}>()
const emit=defineEmits<{
  close:[]; updated:[agents:api.AgentProfile[]]; manage:[kind:'model'|'mcp'|'skill']; use:[id:string]
}>()
const modal=ref<HTMLDialogElement>()
const draft=ref<api.AgentConfig>()
const original=ref<api.AgentProfile>()
const busy=ref(false)
const error=ref('')
const message=ref('')
const query=ref('')
let baseline=''
const modelName=(id?:string|null)=>id ? props.models.find(m=>m.id===id)?.name ?? '模型缺失'
  : props.mode==='demo'?'系统默认 · 本地演示':'系统默认'
const results=computed(()=>props.agents.filter(a=>
  (a.name+' '+modelName(a.modelId)).toLowerCase().includes(query.value.toLowerCase())))
function reset() {
  error.value=message.value=''
  modal.value?.scrollTo(0,0)
}
async function perform(action:()=>Promise<void>) {
  if (busy.value) return
  busy.value=true
  reset()
  try { await action() }
  catch (err) { error.value=(err as Error).message;modal.value?.scrollTo(0,0) }
  finally { busy.value=false }
}
function start(profile?:api.AgentProfile,seed?:api.AgentConfig) {
  reset()
  original.value=profile
  const s=profile ?? seed
  draft.value={name:s?.name ?? '',modelId:s?.modelId ?? '',systemPrompt:s?.systemPrompt ?? '',
    enabled:s?.enabled ?? true,skillIds:[...s?.skillIds ?? []],mcpTools:[...s?.mcpTools ?? []]}
  baseline=JSON.stringify(draft.value)
}
function leave(close=false) {
  if (busy.value || (draft.value && baseline!==JSON.stringify(draft.value) && !window.confirm('放弃尚未保存的修改？'))) return
  reset()
  draft.value=undefined
  if (close || props.editId || props.seed) emit('close')
}
async function reload() {
  const agents=await api.agents()
  emit('updated',agents)
  return agents
}
function save() {
  if (!draft.value) return
  perform(async ()=>{
    const saved=await api.saveAgent(draft.value!,original.value)
    emit('updated',[...props.agents.filter(a=>a.id!==saved.id),saved].sort((a,b)=>a.name.localeCompare(b.name)))
    draft.value=undefined
    if (props.seed && saved.enabled) emit('use',saved.id)
    if (props.editId || props.seed) return emit('close')
    query.value=''
    message.value='已保存「'+saved.name+'」'
  })
}
function toggle(s:api.AgentProfile) {
  if (s.enabled && !window.confirm('停用后，引用此智能体的工作流将无法运行。确认停用？')) return
  perform(async ()=>{await api.enableAgent(s);await reload()})
}
function remove(s:api.AgentProfile) {
  if (window.confirm('确认删除智能体「'+s.name+'」？关联的模型、MCP 服务和 Skill 将保留。'))
    perform(async ()=>{await api.deleteAgent(s);await reload()})
}
onMounted(()=>{
  modal.value?.showModal()
  perform(async ()=>{
    const agents=await reload()
    if (props.editId) {
      const agent=agents.find(a=>a.id===props.editId)
      if (!agent) throw new Error('智能体不存在，请重新选择')
      start(agent)
    } else if (props.seed) start(undefined,props.seed)
  })
})
</script>

<template>
  <dialog ref="modal" aria-label="智能体管理" @cancel.prevent="leave(!draft)">
    <div class="head">
      <button v-if="draft && !seed && !editId" :disabled="busy" aria-label="返回智能体列表" @click="leave()"><ArrowLeft/></button>
      <Bot v-else/>
      <h2>{{draft ? (original?'编辑智能体':'新建智能体') : '智能体管理'}}</h2>
      <button aria-label="关闭" :disabled="busy" @click="leave(true)"><X/></button>
    </div>
    <div class="body">
      <p v-if="error" role="alert" class="error">{{error}}</p>
      <p v-if="message" role="status" class="ok">{{message}}</p>
      <form v-if="draft" @submit.prevent="save">
        <fieldset :disabled="busy">
          <div class="pair">
            <label>智能体名称<input v-model.trim="draft.name" maxlength="80" required placeholder="例如 设备故障研判"/></label>
            <div>
              <div class="model-heading">
                <label for="agent-model">大模型</label>
                <button type="button" @click="emit('manage','model')"><Cpu/>管理模型</button>
              </div>
              <select id="agent-model" v-model="draft.modelId">
                <option value="">{{modelName()}}</option>
                <option v-if="draft.modelId && !models.some(m=>m.id===draft?.modelId)" :value="draft.modelId" disabled>模型缺失 · 请重新选择</option>
                <option v-for="m in models" :key="m.id" :value="m.id" :disabled="!m.enabled">
                  {{m.name}} · {{m.modelName}}{{m.enabled?'':' · 已停用'}}
                </option>
              </select>
            </div>
          </div>
          <label>系统提示词<textarea v-model="draft.systemPrompt" required maxlength="4000" rows="5"
            placeholder="描述智能体的职责、工作步骤、工具使用条件和输出要求"/></label>
          <p v-if="!draft.modelId && mode==='demo'" class="warn">演示模型只回显输入。使用工具和 Skill 需选择支持工具调用的模型。</p>
          <div class="pair form">
            <div>
              <ToolPicker :servers="servers" :selected="draft.mcpTools" :disabled="busy"
                @change="draft.mcpTools=$event" @manage="emit('manage','mcp')"/>
            </div>
            <div>
              <SkillPicker :skills="skills" :selected="draft.skillIds" :disabled="busy"
                @change="draft.skillIds=$event" @manage="emit('manage','skill')"/>
            </div>
          </div>
          <label class="check"><input v-model="draft.enabled" type="checkbox"/>启用智能体</label>
          <p v-if="original" class="warn">保存将影响所有引用此智能体的工作流，包括历史版本和已有对话的下一轮。</p>
          <p v-else>提示词会以明文保存，请勿填写密钥。只勾选允许此智能体使用的工具和 Skill。</p>
        </fieldset>
        <div class="end">
          <button type="button" :disabled="busy" @click="leave()">取消</button>
          <button class="primary" :disabled="busy" type="submit">{{seed && draft.enabled?'保存并使用':'保存智能体'}}</button>
        </div>
      </form>
      <template v-else>
        <div class="intro">
          <div><h3>全部智能体 · {{agents.length}}</h3><p>配置一次，可在多个工作流中使用。</p></div>
          <button class="primary" :disabled="busy" @click="start()"><Plus/>新建智能体</button>
        </div>
        <input type="search" v-if="agents.length" v-model.trim="query" aria-label="查找智能体" placeholder="搜索智能体或模型名称"/>
        <div v-if="!results.length && !busy" class="empty">
          <Bot/><h3>{{agents.length?'未找到匹配的智能体':'还没有智能体'}}</h3>
          <p v-if="!agents.length">新建智能体，或在画布中将现有节点配置另存为智能体。</p>
        </div>
        <article v-for="s in results" :key="s.id">
          <div class="name-row"><b>{{s.name}}</b><span :class="{on:s.enabled}">{{s.enabled?'已启用':'已停用'}}</span><small>v{{s.version+1}}</small></div>
          <p class="prompt">{{s.systemPrompt}}</p>
          <div class="tags"><span>{{modelName(s.modelId)}}</span><span>MCP 工具 · {{s.mcpTools.length}}</span><span>Skill · {{s.skillIds.length}}</span></div>
          <div class="tools-row">
            <button :disabled="busy" @click="start(s)"><Pencil/>编辑</button>
            <button :disabled="busy" @click="toggle(s)"><Power/>{{s.enabled?'停用':'启用'}}</button>
            <button :disabled="busy" @click="remove(s)"><Trash2/>删除</button>
          </div>
        </article>
      </template>
    </div>
  </dialog>
</template>

<style scoped src="./config-dialog.css"></style>
<style scoped>
dialog { width:min(800px,95vw) }
.end { position:sticky; bottom:0; background:white; padding:12px 22px; border-top:1px solid var(--line); margin:16px -22px -22px }
.head { z-index:1 }
.pair { grid-template-columns:repeat(2,minmax(0,1fr)); gap:20px }
.pair.form { padding:0 }
.pair:not(.form) .model-heading { margin:0; height:20px }
input:not([type=checkbox]),select,textarea { display:block; margin-top:7px; width:100%; padding:10px; border:1px solid #cdd8df; border-radius:9px; background:white; color:inherit; font:inherit; font-weight:400 }
textarea { resize:vertical; line-height:1.65 }
.tags { margin-top:10px; display:flex; gap:7px; flex-wrap:wrap }
.tags span { white-space:normal }
.prompt { display:-webkit-box; -webkit-line-clamp:2; -webkit-box-orient:vertical; overflow:hidden }
@media(max-width:620px) { .pair { grid-template-columns:1fr; gap:14px } }
</style>
