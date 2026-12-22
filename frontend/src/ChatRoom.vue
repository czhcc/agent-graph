<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { ArrowUp, Bot, ChevronLeft, ChevronRight, CircleCheck, CircleX, Clock3, FileClock,
  ListTree, LoaderCircle, MessagesSquare, PanelLeft, Plus, Trash2, Workflow as Graph, X } from '@lucide/vue'
import * as api from './api'
import MarkdownText from './MarkdownText.vue'
import CallTimeline from './CallTimeline.vue'
import VariableTrace from './VariableTrace.vue'
import { catalog } from './nodes'
import { externalAccess, type Workflow } from './workflow'
import { useConfirmation } from './confirmation'

const ask = useConfirmation()

const agents = defineModel<api.AgentProfile[]>('agents',{required:true})
const props = defineProps<{models:api.ModelProfile[]; workflow:Workflow; base?:api.Binding; dirty:boolean}>()
const emit = defineEmits<{ saved:[snapshot:api.Snapshot]; open:[snapshot:api.Snapshot]; editor:[] }>()
const key = 'agent-graph.chat'
const list = ref<api.Chat[]>([])
const page = ref(0)
const more = ref(false)
const chat = ref<api.Chat>()
const messages = ref<api.Message[]>([])
const earlier = ref(false)
const flows = ref<api.Entry[]>([])
const selected = ref('')
const kind = ref<api.Chat['kind']>('WORKFLOW')
const selectedAgent = ref('')
const direct = computed(() => kind.value==='AGENT')
const agent = computed(() => agents.value.find(a=>a.id===selectedAgent.value))
const current = computed(() => direct.value ? undefined : flows.value.find(w=>w.id===selected.value))
const needsSave = computed(() => !direct.value && !chat.value && !current.value && (!props.base || props.dirty))
const name = computed(() => {
  if (chat.value) return chat.value.kind==='AGENT' ? chat.value.agentName : chat.value.workflowName
  if (direct.value) return agent.value?.name ?? '选择智能体'
  return current.value?.name ?? props.workflow.name
})
const version = computed(() => chat.value?.kind==='WORKFLOW' ? chat.value.revision : current.value?.revision ?? props.base?.revision)
const trace = ref<api.Trace>()
const input = ref('')
const scroller = ref<HTMLElement>()
const composer = ref<HTMLTextAreaElement>()
const pending = ref(false)
const error = ref('')
const deleteError = ref('')
const mode = ref('')
const target = computed(() => chat.value?.kind==='WORKFLOW' ? [chat.value.workflowId,chat.value.revision] as const :
  current.value ? [current.value.id,current.value.revision] as const : null)
const pinned = ref<Workflow>()
const ready = computed(() => !!mode.value && (direct.value ? !!agent.value?.enabled : !target.value || !!pinned.value))
const unavailable = computed(() => direct.value && !!selectedAgent.value && !agent.value?.enabled)
function modelLabel(id?:string|null) {
  if (!id) return mode.value==='demo' ? '当前为演示回显，请在智能体或节点配置中选择模型。' : '使用系统默认模型'
  const model=props.models.find(m=>m.id===id)
  return model?.enabled ? '使用模型 · '+model.name+' / '+model.modelName : '引用的模型缺失或已停用'
}
const modelInfo = computed(()=>{
  if (!ready.value) return ''
  if (direct.value) return modelLabel(agent.value?.modelId)
  const nodes=(pinned.value ?? props.workflow).nodes.filter(n=>n.type==='AGENT'||n.type==='LLM')
  if (nodes.length!==1) return ''
  const node=nodes[0]!
  const profile=agents.value.find(a=>a.id===node.agentId)
  if (node.agentId && !profile?.enabled) return '引用的智能体缺失或已停用'
  return modelLabel(profile ? profile.modelId : node.modelId)
})
const external = computed(() => direct.value ? !!agent.value?.modelId || mode.value==='openai'
  : externalAccess(pinned.value ?? props.workflow, mode.value, agents.value))
function switchKind(next:api.Chat['kind']) {
  if (chat.value || pending.value) return
  error.value=''
  kind.value=next
}
const sidebar = ref(window.innerWidth > 900)
const inspector = ref(window.innerWidth > 1020)
const variableTab=ref(false)
const running = computed(() => messages.value.at(-1)?.status === 'RUNNING')
const date = (s:string) => new Date(s).toLocaleString('zh-CN',{month:'numeric',day:'numeric',hour:'2-digit',minute:'2-digit',hour12:false})
const gate=ref<api.Trace['steps'][number]>()
const waiting=computed(()=>messages.value.at(-1)?.status==='WAITING')
const status = {WAITING:'等待处理',RUNNING:'执行中',SUCCEEDED:'已完成',FAILED:'执行失败'}
watch(target, async (key,prev,cleanup) => {
  if (prev && key && prev[0]===key[0] && prev[1]===key[1] && pinned.value) return
  pinned.value = undefined
  if (!key) return
  let stale = false
  cleanup(() => { stale = true })
  try {
    const data = await api.openVersion(key[0],key[1])
    if (!stale) pinned.value = data.workflow
  } catch (e) { if (!stale) error.value = (e as Error).message }
})
const live = ref<api.Trace>()
const generating = computed(()=>live.value?.steps.filter(step=>step.status==='RUNNING' &&
  (step.type==='AGENT'||step.type==='LLM') && step.output) ?? [])
let source:EventSource|undefined
let retry:number|undefined
let disposed = false
let epoch = 0
let inspecting = 0

function stop() {
  window.clearTimeout(retry)
  source?.close()
  source=undefined
  live.value=undefined
  epoch++
  inspecting++
}
onUnmounted(()=>{ disposed=true; stop() })
async function task(fn:()=>Promise<void>) {
  if (pending.value) return
  pending.value = true
  error.value = ''
  deleteError.value = ''
  try { await fn() }
  catch (e) { error.value = (e as Error).message }
  finally {
    pending.value = false
    if (fn === send) nextTick(() => composer.value?.focus())
  }
}
async function loadList(index:number):Promise<void> {
  const data = await api.chats(index)
  if (index > 0 && !data.items.length) return loadList(index-1)
  list.value = data.items
  page.value = index
  more.value = data.hasNext
}
async function removeChat(item:api.Chat) {
  if (!await ask({
    title:'删除对话？', action:'确认删除', danger:true,
    message:'「'+item.title+'」的全部 '+item.turnCount+' 轮消息、调试记录和会话变量都将永久删除，无法恢复。'
  })) return
  task(async () => {
    try {
      await api.deleteChat(item)
      list.value = list.value.filter(row => row.id !== item.id)
      if (chat.value?.id === item.id) fresh()
    } catch (e) {
      deleteError.value = (e as Error).message
    }
    await loadList(page.value)
  })
}
async function bottom() {
  await nextTick()
  if (scroller.value) scroller.value.scrollTop = scroller.value.scrollHeight
}
function mobileClose() {
  if (window.innerWidth <= 900) sidebar.value = false
  if (window.innerWidth <= 1020) inspector.value = false
}
function fresh() {
  variableTab.value=false
  stop()
  sessionStorage.removeItem(key)
  chat.value = undefined
  if (!agent.value?.enabled) selectedAgent.value=''
  gate.value=undefined
  trace.value = undefined
  messages.value = []
  earlier.value = false
  input.value = error.value = selected.value = ''
  mobileClose()
  nextTick(() => composer.value?.focus())
}
function applyTrace(data:api.Trace) {
  const row = messages.value.find(m => m.id===data.message.id)
  if (!row) return
  const el = scroller.value
  const follow = !el || el.scrollHeight-el.scrollTop-el.clientHeight < 90
  Object.assign(row,data.message)
  if (row===messages.value.at(-1)) gate.value=row.status==='WAITING' ? data.steps.at(-1) : undefined
  if (!trace.value || trace.value.message.id===row.id) trace.value=data
  live.value=row.status==='RUNNING' ? data : undefined
  if (follow) void bottom()
}

// Frames replace only changed nodes. The terminal frame always carries the entire saved turn.
// Reopening a stream never repeats the POST or re-executes a tool.
function followTurn(id:string, message:api.Message, generation:number) {
  if (disposed || generation!==epoch) return
  const events=api.turnEvents(id,message.id)
  source=events
  const steps=new Map<string,api.Trace['steps'][number]>()
  const reconnect=()=>{
    events.close()
    if (source!==events || generation!==epoch) return
    source=undefined
    retry=window.setTimeout(async()=>{
      if (generation!==epoch) return
      try {
        const data=await api.trace(id,message.id)
        if (generation!==epoch) return
        if (data.message.status==='RUNNING') followTurn(id,data.message,generation)
        else applyTrace(data)
      } catch(e) {
        if (generation===epoch) error.value=(e as Error).message
      }
    },900)
  }
  events.onerror=reconnect
  events.addEventListener('turn',event=>{
    if (generation!==epoch || source!==events) return
    let frame:api.StreamFrame
    try { frame=JSON.parse(event.data) } catch { reconnect(); return }
    if (frame.message) {
      events.close()
      source=undefined
      applyTrace({message:frame.message,steps:frame.steps})
      if (frame.message.status==='RUNNING') retry=window.setTimeout(()=>followTurn(id,message,generation),1200)
      return
    }
    for (const step of frame.steps) steps.set(step.id,step)
    const snapshot=[...steps.values()]
    const intermediate=snapshot.filter(s=>s.type==='OUTPUT'&&s.status==='SUCCEEDED').map(s=>s.output).join('\n')
    applyTrace({message:{...message,intermediate},steps:snapshot})
  })
}

async function open(id:string, preserveInput=false) {
  const draft = preserveInput ? input.value : ''
  const data = await api.chatHistory(id)
  fresh()
  input.value = draft
  sessionStorage.setItem(key,id)
  kind.value = data.chat.kind
  selectedAgent.value = data.chat.kind==='AGENT' ? data.chat.agentId : ''
  chat.value = data.chat
  messages.value = data.messages
  earlier.value = data.hasEarlier
  await bottom()
  const last = data.messages.at(-1)
  if (last?.status==='RUNNING') followTurn(id,last,epoch)
  else if (last) applyTrace(await api.trace(id,last.id))
}
async function older() {
  const data = await api.chatHistory(chat.value!.id,messages.value[0].turnNumber)
  const height = scroller.value!.scrollHeight
  messages.value.unshift(...data.messages)
  earlier.value = data.hasEarlier
  await nextTick()
  scroller.value!.scrollTop += scroller.value!.scrollHeight - height
}
async function inspect(message:api.Message) {
  const serial = ++inspecting
  inspector.value = true
  if (window.innerWidth <= 900) sidebar.value = false
  try {
    if (live.value?.message.id===message.id) {
      trace.value=live.value
      return
    }
    const data = await api.trace(chat.value!.id,message.id)
    if (serial === inspecting) trace.value = data
  } catch (e) { if (serial === inspecting) error.value = (e as Error).message }
}
async function openCanvas() {
  if (chat.value?.kind!=='WORKFLOW') return
  if (props.dirty && !await ask({
    title:'替换当前画布？', action:'确认替换', danger:true,
    message:'打开会话对应的工作流版本会覆盖当前画布，未保存的修改将丢失。'
  })) return
  emit('open',await api.openVersion(chat.value.workflowId,chat.value.revision))
}
async function submitMessage(text:string) {
  if (chat.value) return api.send(chat.value,text)
  if (direct.value) return api.startAgentChat(selectedAgent.value,text)
  if (current.value) return api.startChat(current.value.id,current.value.revision,text)
  if (props.base && !props.dirty) return api.startChat(props.base.id,props.base.revision,text)
  const saved = await api.saveWorkflow(props.workflow,'从画布发起对话',props.base)
  emit('saved',saved)
  flows.value = [{id:saved.id, revision:saved.revision, name:saved.workflow.name,
    archived:false, updatedAt:saved.createdAt}, ...flows.value.filter(w => w.id !== saved.id)]
  return api.startChat(saved.id,saved.revision,text)
}
async function resume(reply:string) {
  const last=messages.value.at(-1)
  if(!chat.value||!last||!waiting.value||!gate.value) return
  const result=await api.resumeChat(chat.value.id,last.id,gate.value.id,reply)
  stop()
  gate.value=undefined
  input.value=''
  trace.value=undefined
  Object.assign(last,result.message)
  followTurn(chat.value.id,last,epoch)
}
async function send() {
  const text = input.value.trim()
  if (running.value || !text || !ready.value) return
  if(waiting.value) {
    if(gate.value?.type==='INPUT') await resume(text)
    return
  }
  const workflow = pinned.value ?? props.workflow
  if (direct.value || workflow.nodes.some(n=>n.agentId)) agents.value=await api.agents()
  if (unavailable.value) return
  const result = await submitMessage(text)
  stop()
  chat.value = result.chat
  sessionStorage.setItem(key,result.chat.id)
  messages.value.push(result.message)
  input.value = ''
  trace.value = {message:result.message,steps:[]}
  await bottom()
  followTurn(result.chat.id,result.message,epoch)
  await loadList(0)
}
function keydown(event:KeyboardEvent) {
  if (!event.shiftKey && !event.isComposing) {
    event.preventDefault()
    task(send)
  }
}
onMounted(() => task(async () => {
  mode.value = (await api.runtime()).mode
  agents.value = await api.agents()
  await loadList(0)
  for (let i=0; ;i++) {
    const part = await api.listWorkflows(false,i)
    flows.value.push(...part.items)
    if (!part.hasNext) break
  }
  const last = sessionStorage.getItem(key)
  if (last && /^[a-f0-9-]{36}$/.test(last)) {
    try { await open(last) }
    catch (e) { sessionStorage.removeItem(key); throw e }
  }
}))
</script>

<template>
  <div class="room" :class="{sidebar,inspector}">
    <aside v-if="sidebar" class="sessions">
      <div class="brand"><MessagesSquare/>对话
        <button class="compact" @click="sidebar=false" aria-label="关闭侧栏"><X/></button>
      </div>
      <button class="primary" @click="fresh" :disabled="pending"><Plus/>新对话</button>
      <h3><FileClock/>历史对话</h3>
      <p v-if="deleteError" class="error" role="alert">{{deleteError}}</p>
      <div class="entries">
        <div v-for="item in list" :key="item.id" class="entry">
          <button class="entry-open" :class="{active:item.id===chat?.id}"
            :disabled="pending" @click="task(()=>open(item.id))">
            <b>{{item.title}}</b>
            <small v-if="item.kind==='AGENT'" class="source agent"><Bot/>智能体 · {{item.agentName}}</small>
            <small v-else class="source"><Graph/>工作流 · {{item.workflowName}} · V{{item.revision}}</small>
            <small>{{date(item.updatedAt)}} · {{item.turnCount}} 轮</small>
          </button>
          <button class="delete-chat" :aria-label="'删除对话：'+item.title"
            :title="item.id===chat?.id && running ? '执行结束后可删除' : '删除对话'"
            :disabled="pending || (item.id===chat?.id && running)" @click="removeChat(item)"><Trash2/></button>
        </div>
        <p v-if="!pending&&!list.length">发送第一条消息后，对话将自动保存在这里。</p>
      </div>
      <div class="pages" v-if="page||more">
        <button aria-label="上一页" :disabled="pending||!page" @click="task(()=>loadList(page-1))"><ChevronLeft/></button>
        {{page+1}}
        <button aria-label="下一页" :disabled="pending||!more" @click="task(()=>loadList(page+1))"><ChevronRight/></button>
      </div>
    </aside>
    <section class="center">
      <div class="top chat-top">
        <button @click="sidebar=!sidebar" title="历史对话" aria-label="历史对话"><PanelLeft/></button>
        <template v-if="!chat">
          <div class="modes" role="group" aria-label="对话方式">
            <button :aria-pressed="direct" :disabled="pending" @click="switchKind('AGENT')"><Bot/>智能体</button>
            <button :aria-pressed="!direct" :disabled="pending" @click="switchKind('WORKFLOW')"><Graph/>工作流</button>
          </div>
          <select v-if="direct" v-model="selectedAgent" aria-label="选择智能体" :disabled="pending" @change="error=''">
            <option value="">请选择智能体</option>
            <option v-for="a in agents" :key="a.id" :value="a.id" :disabled="!a.enabled">
              {{a.name}}{{a.enabled?'':'（已停用）'}}
            </option>
          </select>
          <select v-else v-model="selected" aria-label="选择工作流" :disabled="pending" @change="error=''">
            <option value="">当前画布 · {{workflow.name}}{{needsSave?' · 待保存':' · V'+version}}</option>
            <option v-for="w in flows" :key="w.id" :value="w.id">{{w.name}} · V{{w.revision}} · {{w.id.slice(0,6)}}</option>
          </select>
        </template>
        <div v-else-if="direct" class="agent-title"><Bot/><b>{{name}}</b></div>
        <button v-else class="flow-link" title="在画布打开本次对话的工作流版本" @click="task(openCanvas)" :disabled="pending">
          <Graph/><b>{{name}}</b> V{{version}}
        </button>
        <button class="toggle" :class="{active:inspector}" @click="inspector=!inspector" aria-label="运行调试"><ListTree/>调试</button>
        <button v-if="!direct" class="design" @click="emit('editor')" :disabled="pending" title="流程设计" aria-label="流程设计"><Graph/><span>流程设计</span></button>
        <button v-if="!sidebar" title="新对话" aria-label="新对话" @click="fresh" :disabled="pending"><Plus/></button>
      </div>
      <div class="thread" ref="scroller">
        <div class="welcome" v-if="!chat">
          <span><Bot v-if="direct"/><Graph v-else/></span>
          <h1>{{name}}</h1>
          <template v-if="direct">
            <p v-if="!agent">{{agents.some(a=>a.enabled)?'在上方选择智能体，即可直接开始对话。':'暂无可用智能体，请先到「智能体管理」新建或启用。'}}</p>
            <template v-else>
              <p>{{modelInfo}}</p>
              <div class="grants"><small>配置 v{{agent.version+1}}</small><small>MCP 工具 · {{agent.mcpTools.length}}</small><small>Skill · {{agent.skillIds.length}}</small></div>
              <p>每轮使用智能体的最新配置，对话和调试记录自动保存。</p>
            </template>
          </template>
          <template v-else>
            <p>{{modelInfo || '输入消息，沿工作流执行一轮对话。'}}</p>
            <p>{{needsSave?'首次发送会先保存当前画布。':'对话将固定使用 V'+version+'，每轮都可以回看节点轨迹。'}}</p>
          </template>
        </div>
        <button class="older" v-if="earlier" @click="task(older)" :disabled="pending">查看更早的消息</button>
        <article v-for="m in messages" :key="m.id">
          <MarkdownText class="question" :text="m.question"/>
          <div class="assistant">
            <span class="avatar"><Bot/></span>
            <div>
              <h3>{{direct?'智能体回复':'工作流回复'}} <small>{{date(m.createdAt)}}</small></h3>
              <MarkdownText class="intermediate" v-if="m.intermediate&&m.intermediate!==m.answer" :text="m.intermediate"/>
              <div v-if="m.status==='RUNNING'" class="answer streaming" aria-busy="true">
                <template v-if="generating.length">
                  <div v-for="step in generating" :key="step.id">
                    <small v-if="!direct" class="draft-node">{{step.label}} · 生成中</small>
                    <MarkdownText :text="step.output"/>
                  </div>
                </template>
                <span v-else>{{direct?'智能体回复中…':'工作流执行中…'}}</span>
              </div>
              <div v-else-if="m.status==='FAILED'" class="answer failed">{{m.answer}}</div>
              <MarkdownText v-else class="answer" :text="m.answer"/>
              <button class="inspect" :class="{active:trace?.message.id===m.id&&inspector}" @click="inspect(m)">
                <ListTree/>第 {{m.turnNumber}} 轮 · {{status[m.status]}}<template v-if="m.status!=='RUNNING'"> · {{m.elapsedMs}} ms</template> <ChevronRight/>
              </button>
            </div>
          </div>
        </article>
      </div>
      <div class="write">
        <div v-if="error" role="alert">{{error}}
          <button v-if="chat" @click="task(()=>open(chat!.id,true))">刷新对话</button>
        </div>
        <div class="decisions" v-if="waiting&&gate?.type==='APPROVAL'">
          <button class="primary" :disabled="pending" @click="task(()=>resume('yes'))">通过</button>
          <button class="outline" :disabled="pending" @click="task(()=>resume('no'))">驳回</button>
        </div>
        <div v-else-if="unavailable" class="unavailable">智能体已停用或删除，历史和调试记录仍可查看。<button @click="fresh">重新选择</button></div>
        <form v-else @submit.prevent="task(send)">
          <textarea ref="composer" aria-label="对话消息" rows="2" maxlength="8000" v-model="input" :disabled="pending"
            placeholder="输入消息，Enter 发送，Shift + Enter 换行" @keydown.enter="keydown"/>
          <div class="bar">
            <small>{{!ready?(direct?'请选择智能体':'正在读取流程…'):waiting?'等待补充信息':external?'可能访问外部服务':'本地运行 · 演示模式'}}</small>
            <button type="submit" class="primary" :disabled="pending||running||!input.trim()||!ready">
              {{running?'执行中':waiting?'继续执行':needsSave?'保存并发送':'发送'}}<ArrowUp/>
            </button>
          </div>
        </form>
      </div>
    </section>
    <aside class="debug" v-if="inspector">
      <div class="top"><ListTree/><h2>{{direct?'智能体调试':'节点调试'}}</h2><button aria-label="关闭调试" @click="inspector=false"><X/></button></div>
      <div v-if="trace" class="log">
        <h3>第 {{trace.message.turnNumber}} 轮 · {{status[trace.message.status]}}<small v-if="trace.message.status!=='RUNNING'"><Clock3/> {{trace.message.elapsedMs}} ms</small></h3>
        <p>{{direct?'智能体':'V'+version}} · {{trace.message.mode}} · 历史上下文 {{trace.message.contextSize}} 轮</p>
        <p class="mono">Run ID · {{trace.message.id}}</p>
        <p class="failed" v-if="trace.message.status==='FAILED'">{{trace.message.answer}}</p>
        <div v-if="!direct" class="trace-tabs">
          <button :aria-pressed="!variableTab" @click="variableTab=false">节点轨迹</button>
          <button :aria-pressed="variableTab" @click="variableTab=true">变量</button>
        </div>
        <template v-if="!direct&&variableTab">
          <p v-if="trace.message.status==='FAILED'">本轮已失败，以下变更未提交到会话。</p>
          <VariableTrace :steps="trace.steps"/>
        </template>
        <template v-else>
        <details v-for="step in trace.steps" :key="trace.message.id+step.id" :class="step.type" :open="direct || step.status==='FAILED' || !!step.events?.length">
          <summary>
            <CircleCheck v-if="step.status==='SUCCEEDED'"/><CircleX v-else-if="step.status==='FAILED'" class="failed"/><LoaderCircle v-else/>
            <b>{{step.label}}</b><small>{{step.status==='RUNNING'?'执行中':step.elapsedMs+' ms'}}</small>
          </summary>
          <div class="info">
            <p>{{catalog[step.type].title}} · {{step.id}} · {{status[step.status]}}</p>
            <p v-if="step.agent">智能体 · {{step.agent}}</p>
            <p v-if="step.model">模型 · {{step.model}}</p>
            <CallTimeline v-if="step.events?.length" :events="step.events"/>
            <template v-else>
              <p v-for="(load,i) in step.skillLoads" :key="'skill-'+i">Skill · {{load.name}} v{{load.version+1}} / {{load.path}} · {{load.status==='SUCCEEDED'?'已加载':'失败'}}</p>
              <p v-for="(call,i) in step.toolCalls" :key="i" :class="{failed:call.status==='FAILED'}">
                MCP · {{call.server}} / {{call.tool}} · {{call.status==='SUCCEEDED'?'成功':'失败'}} · {{call.elapsedMs}} ms
              </p>
            </template>
            <h4 v-if="step.branch">分支 · {{step.type==='APPROVAL'?(step.branch==='yes'?'通过':'驳回'):step.branch==='yes'?'是':'否'}} ({{step.branch}})</h4>
            <h4>输入</h4><pre>{{step.input}}</pre>
            <template v-if="step.status==='SUCCEEDED' || (step.status==='RUNNING' && step.output)"><h4>输出</h4><pre>{{step.output}}</pre></template>
          </div>
        </details>
        <p v-if="!direct&&trace.steps.length">点击节点查看输入、输出与分支。</p>
        </template>
      </div>
      <div class="empty" v-else><ListTree/><p v-if="direct">发送后可查看本轮的模型、工具调用、Skill 加载、输入输出和耗时。</p><p v-else>发送消息后，这里会按执行顺序显示节点状态、输入输出和耗时。</p></div>
    </aside>
  </div>
</template>

<style scoped>
.intermediate { overflow-wrap:anywhere; padding:10px; margin-top:8px; background:#f3f7fa; border-radius:8px }
.decisions { justify-content:center; padding:12px }

.room { position:relative; display:flex; min-height:0; height:100dvh; background:white; overflow:hidden; border:0 }
.sessions,.center { display:flex; flex-direction:column; min-width:0 }
.sessions { width:242px; flex:none; background:#f5f8fa; border-right:1px solid var(--line); padding:0 14px }
.brand,.pages,.top,.bar,.log small,.assistant { display:flex; align-items:center; gap:9px }
.brand { height:68px; flex:none; font-size:18px; font-weight:700; padding-left:5px }
.sessions h3 { margin:26px 8px 10px; color:var(--muted); font-weight:500 }
.entries { flex:1; overflow:auto }
.entry { position:relative; margin-bottom:3px }
.entry-open { display:block; text-align:left; width:100%; padding:12px; white-space:normal }
.entry-open b { padding-right:30px }
.delete-chat { position:absolute; top:4px; right:4px; padding:9px; color:var(--muted) }
.delete-chat:is(:hover,:focus-visible):not(:disabled) { color:#b54246; background:#fce7e7 }
.entries b,.entries small,.flow-link b { display:block; overflow:hidden; white-space:nowrap; text-overflow:ellipsis }
.entries small { margin-top:3px }
.entries p { padding:10px; line-height:1.8 }
.active,.active:hover:not(:disabled) { background:#dcf1ec; color:#086f63 }
.pages { justify-content:center }
.avatar,.welcome span { display:grid; place-items:center; width:32px; height:32px; border-radius:10px; background:var(--soft); color:var(--teal); font-weight:600; flex:none }
.toggle,.debug .top button,.compact { margin-left:auto }
.center { flex:1; container-type:inline-size }
.source svg { width:14px; height:14px; vertical-align:-3px; margin-right:4px }
.source.agent { color:#7653bf }
.modes,.agent-title,.grants { display:flex; align-items:center; gap:6px }
.modes { background:#eef2f6; padding:3px; border-radius:10px; gap:1px }
.chat-top .modes button { font-size:13px; padding:7px 10px; gap:5px; color:#627487 }
.modes button[aria-pressed=true] { background:white; color:var(--teal); font-weight:600; box-shadow:0 1px 4px #24456315 }
.agent-title { min-width:0; color:#6848b2 }
.agent-title b { overflow:hidden; white-space:nowrap; text-overflow:ellipsis }
.agent-title svg,.flow-link svg { flex:none; width:18px }
.grants { flex-wrap:wrap; justify-content:center; margin:6px auto }
.grants small { background:#f1f5f8; border-radius:6px; padding:4px 9px }
.unavailable { color:var(--muted); padding:12px; background:#f7f8fa; border-radius:10px }
.unavailable button { color:var(--teal) }
.chat-top select { flex:1; max-width:360px }
@container (max-width:650px) {
  .design span { display:none }
  .chat-top .modes button { padding:7px 8px }
}
@container (max-width:500px) {
  .center .chat-top { flex-wrap:wrap; padding:8px; height:auto; gap:3px }
  .chat-top select { order:1; flex-basis:100%; max-width:none }
  .agent-title,.chat-top .flow-link { flex:1 }
  .chat-top .modes svg { display:none }
  .center .chat-top button { padding:6px; font-size:12px }
  .center .welcome { padding-inline:0 }
}
.top { height:68px; padding:0 14px; border-bottom:1px solid var(--line); flex:none; gap:5px }
.top button { padding:9px }
.flow-link,select { min-width:0; padding:8px; background:#f4f7fa; border-radius:8px; border:none; color:#34455c; font:inherit; font-size:13px; cursor:pointer }
.thread { flex:1; overflow:auto; padding:18px clamp(16px,4vw,80px) }
.welcome,.empty { display:grid; justify-items:center; text-align:center; align-content:center; gap:8px; min-height:75%; padding:22px }
.welcome span { width:62px; height:62px; border-radius:20px }
.welcome svg { width:31px; height:31px }
.welcome h1 { font-size:23px; margin:10px 0 4px; overflow-wrap:anywhere }
.welcome p,.empty p { font-size:14px; line-height:1.8 }
.older { margin:auto; color:var(--teal) }
article,.write { max-width:820px; margin:auto }
article { padding:12px 0 }
pre { white-space:pre-wrap; overflow-wrap:anywhere; line-height:1.8 }
.question { background:#e2f5f0; padding:11px 16px; border-radius:15px 15px 3px 15px; width:fit-content; max-width:86%; margin-left:auto; color:#123e39 }
.assistant { align-items:flex-start; gap:12px; margin:22px 0 4px }
.assistant>div { min-width:0 }
.avatar { background:var(--teal); color:white }
.avatar svg { width:20px }
.assistant h3 { padding-top:5px }
.assistant small { margin-left:4px }
.answer { margin:8px 0 12px; font-size:15px; overflow-wrap:anywhere }
.streaming>span { color:var(--muted); font-size:13px }
.draft-node { display:block; margin:0 0 6px; color:var(--teal) }
.streaming::after { content:''; display:inline-block; width:7px; height:12px; background:var(--teal); border-radius:2px; animation:pulse 1s infinite alternate }
@keyframes pulse { to { opacity:.2 } }
@media(prefers-reduced-motion:reduce) { .streaming::after { animation:none } }
.inspect { font-size:12px; padding:6px 10px; color:#526883; border:1px solid var(--line); gap:5px }
.inspect.active { color:var(--teal); border-color:#c9eae2 }
.write { padding:12px 22px 24px; width:100% }
form { padding:14px; border-radius:16px; border:1px solid #cbd6dd; box-shadow:0 5px 22px #1927400c }
form:focus-within { border-color:#58a79e; box-shadow:0 0 0 3px #edf8f6 }
textarea { width:100%; border:none; outline:none; resize:vertical; max-height:22vh }
.bar { justify-content:space-between; margin-top:6px }
.bar button { padding:8px 14px }
[role=alert],.failed { color:#b7394b }
[role=alert] { margin-bottom:8px; display:flex; align-items:center; justify-content:space-between }
.debug { width:clamp(310px,27vw,440px); flex:none; border-left:1px solid var(--line) }
.debug .top { position:sticky; top:0; z-index:1; background:white; gap:10px; padding-left:20px }
.debug .top>svg,.empty svg { color:var(--teal); width:19px }
.log { padding:22px 18px }
.trace-tabs { display:flex; padding:3px; border-radius:9px; background:#eff3f7 }
.trace-tabs button { flex:1; padding:6px; font-size:13px }
.trace-tabs [aria-pressed=true] { color:var(--teal); background:white; box-shadow:0 1px 3px #182c4218 }
.log small svg { width:13px; height:13px }
.log p { margin:7px 0; overflow-wrap:anywhere }
.mono { font:11px/1.7 monospace; margin-bottom:20px!important }
details { margin:10px 0; border:1px solid var(--line); border-radius:10px }
summary { display:flex; align-items:center; padding:13px 11px; gap:8px }
summary svg { width:17px; height:17px; color:var(--teal); flex:none }
summary svg.failed { color:#b7394b }
summary small { margin-left:auto; white-space:nowrap }
summary::after { content:'›'; font-size:17px; color:var(--muted) }
details[open] summary { background:var(--bg); color:var(--fg); border-radius:9px 9px 0 0 }
details[open] summary::after { transform:rotate(90deg) }
.info { padding:6px 12px 12px }
h4 { font-size:12px; margin:10px 0 5px }
pre { background:#f5f7fa; border-radius:6px; padding:8px; font-size:12px; margin:0; max-height:250px; overflow:auto }
.compact { display:none }
@media(max-width:1020px) {
  .debug { position:absolute; right:0; inset-block:0; z-index:5; width:min(100%,380px); box-shadow:-12px 0 40px #182c4217 }
}
@media(max-width:900px) {
  .sessions { position:absolute; left:0; inset-block:0; z-index:6; box-shadow:12px 0 40px #182c4217 }
  .compact { display:flex }
}
@media(max-width:580px) {
  .top { padding:0 5px; gap:2px }
  .top button { padding:7px; gap:4px; font-size:12px }
  .write { padding:10px }
  .thread { padding:10px 15px }
}
</style>
