<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { Archive, ArrowLeft, ArrowRight, ArrowUpRight, Bot, GitBranch, ClipboardCheck, FolderOpen, Plus, Workflow } from '@lucide/vue'
import * as api from './api'
import { useConfirmation } from './confirmation'

const ask = useConfirmation()

const props=defineProps<{dirty:boolean;base?:api.Binding}>()
const emit=defineEmits<{
  create:[withAgent:boolean]
  sample:[kind:'route'|'approval']
  loaded:[snapshot:api.Snapshot]
  archived:[id:string]
}>()
const pending = ref(false)
const error = ref('')
const archived = ref(false)
const page = ref(0)
const next = ref(false)
const entries = ref<api.Entry[]>([])
const time = (date: string) => new Date(date).toLocaleString('zh-CN', {hour12:false})
async function perform(task: () => Promise<void>) {
  if (pending.value) return
  pending.value = true
  error.value = ''
  try { await task() }
  catch (e) { error.value = (e as Error).message }
  finally { pending.value = false }
}
async function fetchPage(index: number, archive = archived.value) {
  const data = await api.listWorkflows(archive, index)
  entries.value = data.items
  next.value = data.hasNext
  archived.value = archive
  page.value = index
}
function load(index: number, archive?: boolean) {
  perform(() => fetchPage(index, archive))
}
async function open(entry: api.Entry) {
  if (props.dirty && !await ask({
    title:'替换当前画布？', action:'确认替换', danger:true,
    message:'打开「'+entry.name+'」会覆盖当前画布，未保存的修改将丢失。'
  })) return
  perform(async () => emit('loaded', await api.openWorkflow(entry.id)))
}
async function archiveEntry(entry: api.Entry) {
  if (!entry.archived && !await ask({
    title:'归档工作流？', action:'确认归档',
    message:'「'+entry.name+'」的历史版本将保留，你可以从已归档列表中移回。'
  })) return
  perform(async () => {
    await api.setArchived(entry)
    if (!entry.archived) emit('archived', entry.id)
    await fetchPage(entries.value.length === 1 ? Math.max(0,page.value-1) : page.value)
  })
}
onMounted(()=>load(0))
</script>

<template>
  <section class="collection flows-collection" aria-label="工作流库">
    <div class="page-content">
      <div class="page-title">
        <div><h1>工作流库</h1><p>从模板开始设计，或打开已保存的工作流。</p></div>
        <button class="primary" @click="emit('create',false)"><Plus/>新建工作流</button>
      </div>
      <h2>快速开始</h2>
      <div class="starters">
        <button @click="emit('create',true)"><i class="tile-icon"><Bot/></i>
          <b>智能体对话</b><small>选择智能体或模型，直接对话</small><ArrowUpRight/></button>
        <button @click="emit('sample','route')"><i class="tile-icon"><GitBranch/></i>
          <b>设备故障分流</b><small>根据故障描述分支处理工单</small><ArrowUpRight/></button>
        <button @click="emit('sample','approval')"><i class="tile-icon"><ClipboardCheck/></i>
          <b>工单审核</b><small>并行研判、汇总与人工确认</small><ArrowUpRight/></button>
      </div>
      <div class="catalog-bar">
        <h2>我的工作流</h2>
        <div class="tabs">
          <button :aria-pressed="!archived" :disabled="pending" @click="load(0,false)">使用中</button>
          <button :aria-pressed="archived" :disabled="pending" @click="load(0,true)">已归档</button>
        </div>
      </div>
      <p v-if="error" class="feedback" role="alert">{{error}}</p>
      <div v-if="entries.length" class="tiles">
        <article v-for="item in entries" :key="item.id">
          <div class="flow-title"><i class="tile-icon"><Workflow/></i><b>{{item.name}}</b><span>V{{item.revision}}</span></div>
          <p>{{time(item.updatedAt)}} 更新 · {{item.id.slice(0,8)}}</p>
          <div class="tools-row">
            <small v-if="item.id===base?.id">当前画布</small>
            <button :title="archived?'取消归档':'归档'" :disabled="pending" @click="archiveEntry(item)">
              <Archive/>{{archived?'取消归档':'归档'}}
            </button>
            <button v-if="!archived" class="open" :disabled="pending" @click="open(item)">打开<ArrowRight/></button>
          </div>
        </article>
      </div>
      <div v-else-if="!error" class="tile-empty">
        <FolderOpen/><h3>{{pending?'正在读取…':archived?'暂无归档':'还没有保存的工作流'}}</h3>
        <p v-if="!archived&&!pending">在画布中点击「保存版本」，工作流就会出现在这里。</p>
      </div>
      <div class="pages" v-if="page||next">
        <button :disabled="pending||!page" @click="load(page-1)"><ArrowLeft/>上一页</button>
        <small>第 {{page+1}} 页</small>
        <button :disabled="pending||!next" @click="load(page+1)">下一页<ArrowRight/></button>
      </div>
    </div>
  </section>
</template>

<style scoped>
.starters { display:grid; grid-template-columns:repeat(3,minmax(0,1fr)); gap:16px; margin:16px 0 36px }
.starters button { position:relative; display:flex; flex-direction:column; align-items:start; white-space:normal;
  background:linear-gradient(110deg,#fff9,var(--tint)),var(--tint); border:1px solid color-mix(in srgb,var(--accent) 17%,white);
  border-radius:15px; text-align:left; padding:20px; gap:5px; overflow:hidden }
.starters button:nth-child(2) { --accent:#496bc7; --tint:#eaf0ff }
.starters button:nth-child(3) { --accent:#8562ce; --tint:#f1ecff }
.starters button:hover { border-color:var(--accent) }
.starters button>svg { position:absolute; right:18px; top:18px; color:var(--accent); width:19px; height:19px }
.starters b { font-size:16px; margin-top:9px }
.starters small { font-size:13px; color:#52657b }
.starters .tile-icon { background:white; box-shadow:0 2px 6px #2045670e }
.tabs,.flow-title,.pages { display:flex; align-items:center; gap:10px }
.tabs { background:#e9eef3; border-radius:10px; padding:3px; gap:0 }
.tabs button { font-size:13px; padding:6px 14px; color:var(--muted) }
.tabs [aria-pressed=true] { color:var(--teal); background:white; box-shadow:0 1px 4px #142d4212 }
.flow-title b { flex:1; font-size:16px }
.flow-title span { color:var(--teal); background:var(--soft); padding:3px 9px; border-radius:6px; font-size:12px }
article p { margin-top:16px }
.tools-row { justify-content:end; color:var(--muted) }
.tools-row button { padding:6px 9px; font-size:13px }
.tools-row small { margin-right:auto }
.open { color:var(--teal); font-weight:600 }
.pages { justify-content:center; margin-top:20px }
@media(max-width:780px) {
  .starters { grid-template-columns:1fr; gap:9px; margin-bottom:22px }
  .starters button { padding:12px 34px 12px 64px }
  .starters .tile-icon { position:absolute; left:12px; top:12px }
  .starters b { margin:0 }
}
</style>
