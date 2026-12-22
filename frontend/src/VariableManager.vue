<script setup lang="ts">
import { computed,onMounted,ref } from 'vue'
import { Braces, Plus, X, Trash2, LockKeyhole, Pencil } from '@lucide/vue'
import {variableTypes,type Workflow,type VariableType} from './workflow'
import {useVariables} from './variableContext'
import * as api from './api'
import { useConfirmation } from './confirmation'

const ask = useConfirmation()

const props=defineProps<{flow:Workflow}>()
const emit=defineEmits<{close:[]}>()
const {definitions,environment}=useVariables()
const tabs={
  vars:{label:'工作流变量',hint:'每轮运行从默认值开始。定义随工作流保存和导出。'},
  conversation:{label:'会话变量',hint:'每个会话单独保存。成功后带入下一轮，试运行使用独立副本。'},
  env:{label:'环境变量',hint:'所有工作流共享，保存后立即生效。导出工作流只包含引用。'},
}
type Scope=keyof typeof tabs
const defaults:Record<VariableType,string>={String:'',Number:'0',Boolean:'false',Object:'{}',Array:'[]'}
const dialog=ref<HTMLDialogElement>()
const scope=ref<Scope>('vars')
const global=computed(()=>scope.value==='env')
const rows=computed(()=>global.value ? environment.value :
  definitions.value.filter(v=>v.scope===scope.value).map(v=>({
    name:v.name,type:v.type,description:v.description,value:v.defaultValue,sensitive:false,version:0})))
const error=ref('')
const busy=ref(false)
const editing=ref<api.EnvironmentEntry>()
const form=ref({name:'',type:'String' as VariableType,description:'',sensitive:false,value:''})
const prefix=computed(()=>scope.value+'.')
function reset(v?:api.EnvironmentEntry){
  editing.value=v
  error.value=''
  form.value={name:v?.name??'',type:v?.type??'String',description:v?.description??'',sensitive:v?.sensitive??false,value:v?.value??''}
}
function tab(next:Scope){
  scope.value=next
  reset()
}
onMounted(async()=>{
  dialog.value?.showModal()
  try { environment.value=await api.environment() }
  catch(e){error.value=(e as Error).message}
})
function inUse(name:string) {
  const key=prefix.value+name
  return props.flow.nodes.some(n=>n.assignments?.some(a=>a.target===key)||
    (global.value&&n.config?.bearer===name)||
    [n.value,...Object.values(n.config??{}),...(n.assignments??[]).map(a=>a.value)]
      .some(s=>[...(s??'').matchAll(/\{\{\s*([^{}]*?)\s*}}/g)].some(m=>m[1]===key||m[1]===key+'?'||m[1].startsWith(key+'.'))))
}
async function remove(v:api.EnvironmentEntry){
  if(inUse(v.name)){error.value='当前画布仍在引用该变量，请先移除引用。';return}
  if (!await ask({
    title:'删除'+tabs[scope.value].label+'？', action:'确认删除', danger:true,
    message:'将删除变量「'+prefix.value+v.name+'」。'+(global.value?'其他引用此变量的工作流将无法运行。':'')
  })) return
  busy.value=true
  try {
    if(global.value){
      await api.deleteEnvironment(v)
      environment.value=environment.value.filter(e=>e.name!==v.name)
    } else definitions.value=definitions.value.filter(d=>d.scope!==scope.value||d.name!==v.name)
    reset()
  } catch(e){error.value=(e as Error).message} finally {busy.value=false}
}
function checkValue(type:VariableType, value:string){
  if(type==='String') return
  let parsed
  try {parsed=JSON.parse(value)} catch {throw Error('请填写有效的 '+type+' 值')}
  if(type==='Boolean'?typeof parsed!=='boolean':type==='Number'?!Number.isFinite(parsed):
    type==='Object'?parsed===null||typeof parsed!=='object'||Array.isArray(parsed):!Array.isArray(parsed))
    throw Error('默认值与 '+type+' 类型不符')
}
async function save(){
  if(busy.value) return
  error.value=''
  const {name,type,value,description,sensitive}=form.value
  if(!/^[a-zA-Z][a-zA-Z0-9_-]{0,47}$/.test(name)||['input','output','branch'].includes(name)){
    error.value='请以字母开头，可用数字、下划线和短横线，避开 input、output 和 branch。';return
  }
  if(!editing.value&&rows.value.some(v=>v.name===name)){error.value='此作用域下已有同名变量';return}
  busy.value=true
  try {
    checkValue(type,value)
    if(scope.value==='env'){
      const saved=await api.saveEnvironment({name,type,description,sensitive,
        value:sensitive&&editing.value&&!value?null:value,expectedVersion:editing.value?.version})
      environment.value=[...environment.value.filter(e=>e.name!==name),saved].sort((a,b)=>a.name.localeCompare(b.name))
    } else {
      if(!editing.value&&definitions.value.length>=64) throw Error('工作流和会话变量合计最多 64 个')
      const entry={name,scope:scope.value,type,description,defaultValue:value}
      definitions.value=editing.value?definitions.value.map(v=>v.scope===entry.scope&&v.name===name?entry:v):[...definitions.value,entry]
    }
    reset()
  } catch(e){error.value=(e as Error).message} finally {busy.value=false}
}
</script>

<template>
  <dialog ref="dialog" aria-label="变量管理" @cancel.prevent="!busy&&emit('close')">
    <div class="heading"><h2><Braces/>变量管理</h2>
      <button aria-label="关闭变量管理" :disabled="busy" @click="emit('close')"><X/></button>
    </div>
    <div class="tabs">
      <button v-for="(t,key) in tabs" :key="key" :aria-pressed="scope===key" :disabled="busy" @click="tab(key)">{{t.label}}</button>
    </div>
    <p class="hint">{{tabs[scope].hint}}</p>
    <div class="layout">
      <section>
        <div class="heading"><h3>已定义 <small>{{rows.length}}</small></h3>
          <button :disabled="busy" @click="reset()"><Plus/>新增变量</button></div>
        <div class="empty" v-if="!rows.length"><Braces/><b>暂无{{tabs[scope].label}}</b><p>先定义变量，再到节点中选择或赋值。</p></div>
        <div v-for="v in rows" :key="v.name" class="entry" :class="{active:editing?.name===v.name}">
          <div>
            <b><LockKeyhole v-if="v.sensitive"/>{{prefix}}{{v.name}}</b> <small>{{v.type}}</small>
            <p v-if="v.description">{{v.description}}</p>
            <code>{{v.sensitive?'••••••':v.value||'空字符串'}}</code>
          </div>
          <button :aria-label="'编辑 '+v.name" :disabled="busy" @click="reset(v)"><Pencil/></button>
          <button :aria-label="'删除 '+v.name" :disabled="busy" @click="remove(v)"><Trash2/></button>
        </div>
      </section>
      <form class="form" @submit.prevent="save">
        <h3>{{editing?'编辑':'新增'}}{{tabs[scope].label}}</h3>
        <label>变量名称<input v-model.trim="form.name" maxlength="48" :disabled="!!editing" required placeholder="例如 city"/></label>
        <label>数据类型<select v-model="form.type" :disabled="form.sensitive||!!editing" @change="form.value=defaults[form.type]">
          <option v-for="type in variableTypes" :key="type">{{type}}</option>
        </select></label>
        <label v-if="global" class="sensitive"><input type="checkbox" v-model="form.sensitive" :disabled="!!editing"
          @change="form.type='String';form.value=''"/>敏感变量 · 仅用于 HTTP Bearer 凭证</label>
        <label>{{global?'变量值':'默认值'}}
          <input v-if="form.sensitive" v-model="form.value" type="password" autocomplete="new-password" maxlength="4000"
            :required="!editing" :placeholder="editing?'留空保留原有凭证':'输入令牌，保存后不显示'"/>
          <select v-else-if="form.type==='Boolean'" v-model="form.value"><option>true</option><option>false</option></select>
          <textarea v-else v-model="form.value" rows="3" maxlength="16000" :placeholder="form.type==='String'?'可留空，请勿填写密钥':'填写合法的 JSON 值'"/>
        </label>
        <label>描述<input v-model="form.description" maxlength="240" placeholder="可选，说明变量用途"/></label>
        <p v-if="error" role="alert">{{error}}</p>
        <div class="buttons"><button v-if="editing" type="button" :disabled="busy" @click="reset()">取消编辑</button>
          <button class="primary" :disabled="busy">{{global?'保存环境变量':'保存变量'}}</button></div>
      </form>
    </div>
  </dialog>
</template>

<style scoped>
dialog { padding:24px; border:0; border-radius:18px; width:min(860px,94vw); color:inherit; max-height:92dvh; box-shadow:0 18px 65px #15253833 }
dialog::backdrop { background:#15253860 }
.heading,.tabs,.entry,.buttons { display:flex; align-items:center; gap:8px }
.heading { justify-content:space-between }
h2 svg,section .heading button { color:var(--teal) }
.tabs { margin:12px 0; border-bottom:1px solid var(--line); overflow:auto }
.tabs button { border-radius:0; border-bottom:2px solid transparent }
.tabs [aria-pressed=true] { border-color:var(--teal); color:var(--teal); font-weight:600 }
.hint { margin:12px 0 18px; font-size:13px }
.layout { display:grid; grid-template-columns:minmax(0,1fr) 340px; gap:20px }
section { max-height:480px; overflow:auto }
.empty { margin-top:82px; display:grid; justify-items:center; gap:8px; color:var(--muted) }
.empty svg { width:38px; height:38px; margin-bottom:6px; color:#6aaba3 }
.entry { border:1px solid var(--line); border-radius:9px; margin:8px 0; padding:12px }
.entry.active { border-color:var(--teal); background:var(--soft) }
.entry>div { min-width:0; flex:1; overflow-wrap:anywhere }
.entry svg { width:15px; height:15px; vertical-align:middle }
.entry small { background:#edf2fa; color:#4061a3; padding:2px 6px; border-radius:4px }
.entry p,.entry code { display:block; margin-top:5px; white-space:nowrap; overflow:hidden; text-overflow:ellipsis }
.entry code { margin-left:0; max-width:100%; width:fit-content }
.entry button { padding:6px }
.form { background:#f5f8fa; border-radius:12px; padding:18px; overflow:visible }
.form h3 { margin:0; padding:0; border:0 }
.form label { margin-top:12px }
.form .sensitive { display:flex; align-items:center; gap:6px; font-size:12px }
.form .sensitive input { width:auto; margin:0 }
.buttons { justify-content:flex-end; margin-top:18px }
[role=alert] { color:#ae2438; margin-top:10px }
@media(max-width:740px){.layout{grid-template-columns:1fr}.empty{margin:12px}section{max-height:190px}dialog{padding:14px}}
</style>
