<script setup lang="ts">
import { computed, defineAsyncComponent, nextTick, onMounted, provide, ref, watch } from 'vue'
import { Variable } from '@lucide/vue'
import { variableKey } from './variableContext'
import type { Assignment } from './workflow'
import VariableTrace from './VariableTrace.vue'
import { Background, Handle, Position, VueFlow, setupVueFlow, type Connection, type Edge } from '@xyflow/vue'
import { PanelLeftClose, PanelLeftOpen, ArrowLeft, BookOpen, Plug, Cpu, LogOut, MessagesSquare, Bot, Check, FolderOpen, Save, History, CircleCheck, Download, GripVertical,
  LayoutGrid, ListChecks, Maximize, Minus, Pencil, Play, Plus, RotateCcw, SlidersHorizontal,
  SquareTerminal, Trash2, Upload, Workflow as GraphLogo, Zap } from '@lucide/vue'
import { catalog, groups, ports } from './nodes'
import VariableField from './VariableField.vue'
import NodeSettings from './NodeSettings.vue'
import { connection, kinds, externalAccess, upstream, branching, type Options, readFlow, writeFlow, usesModel, type ToolRef, type Card, type Kind, type Result } from './workflow'
import { migrateAdmin } from './admin'
import * as api from './api'
import AgentPanel from './AgentPanel.vue'
import SkillPanel from './SkillPanel.vue'
import SkillPicker from './SkillPicker.vue'
import McpPanel from './McpPanel.vue'
import ToolPicker from './ToolPicker.vue'
import ModelPanel from './ModelPanel.vue'
import WorkflowLibrary from './WorkflowLibrary.vue'
import VersionPanel from './VersionPanel.vue'
import sample from './example.json'
import approval from './approval.json'
import variableSample from './variables.json'
import { useConfirmation } from './confirmation'

const ask = useConfirmation()

const ChatRoom = defineAsyncComponent(() => import('./ChatRoom.vue'))
const VariableManager=defineAsyncComponent(()=>import('./VariableManager.vue'))
defineEmits<{ logout: [] }>()
defineProps<{user:string}>()
const menus = [
  {id:'chat', title:'对话', icon:MessagesSquare},
  {id:'agents', title:'智能体管理', icon:Bot},
  {id:'models', title:'模型管理', icon:Cpu},
  {id:'mcp', title:'MCP 服务', icon:Plug},
  {id:'skills', title:'Skill 管理', icon:BookOpen},
  {id:'flows', title:'工作流库', icon:FolderOpen},
] as const
type Page = typeof menus[number]['id'] | 'editor'
const previous=sessionStorage.getItem('agent-graph.view')
const view=ref<Page>(previous==='editor' ? previous : menus.find(m=>m.id===previous)?.id ??
  (sessionStorage.getItem('agent-graph.chat') ? 'chat' : 'flows'))
const collapsed=ref(window.innerWidth<1100)
watch(view,page=>sessionStorage.setItem('agent-graph.view',page))
function go(page:Page) {
  if (view.value==='editor' && page==='chat') sessionStorage.removeItem('agent-graph.chat')
  view.value=page
}
function backToEditor() {
  go('editor')
  nextTick(() => fitView(fitOptions))
}
const search = ref('')
const matches = computed(()=>groups.map(g=>({...g,items:g.items.filter(k=>
  (g.title+catalog[k].title+catalog[k].desc+k).toLowerCase().includes(search.value.trim().toLowerCase()))})).filter(g=>g.items.length))
const storageKey = 'agent-graph.draft.v1'
const example = JSON.stringify(sample)
const message = ref('')
const failure = ref(false)
function notice(text: string, error = false) { message.value = text; failure.value = error }
const base = ref<api.Binding>()
const agentPanel = ref<{editId?:string;seed?:api.AgentConfig}>()
const agents = ref<api.AgentProfile[]>([])
const findAgent = (id?:string)=>agents.value.find(a=>a.id===id)
function agentLabel(id:string) {
  const a=findAgent(id)
  return a ? a.name+(a.enabled?' · v'+(a.version+1):' · 已停用') : '智能体缺失 · 请重新选择'
}
function manage(kind:'model'|'mcp'|'skill') {
  if (kind==='model') modelPanel.value=true
  if (kind==='mcp') mcpPanel.value=true
  if (kind==='skill') skillPanel.value=true
}
const modelPanel = ref(false)
const skillPanel = ref(false)
const skills = ref<api.Skill[]>([])
const mcpPanel = ref(false)
const servers = ref<api.McpServer[]>([])
const models = ref<api.ModelProfile[]>([])
const lookup = (id?:string) => models.value.find(m => m.id === id)
function modelLabel(id?:string) {
  if (!id) return mode.value === 'demo' ? '系统默认 · 演示回显' : '系统默认'
  const item = lookup(id)
  return item ? item.name + (item.enabled ? '' : ' · 已停用') : '模型缺失 · 请重新选择'
}
const versionPanel = ref<'history'|'save'>()
function restore() {
  try {
    const raw = localStorage.getItem(storageKey) ?? example
    const data = JSON.parse(raw)
    if (!data.workflow) return readFlow(raw) // Original local-only format.
    const view = readFlow(JSON.stringify(data.workflow))
    if (typeof data.base?.id === 'string' && /^[a-f0-9-]{36}$/.test(data.base.id)
      && Number.isInteger(data.base.revision) && data.base.revision > 0
      && typeof data.base.baseline === 'string') base.value = data.base
    return view
  }
  catch { notice('本地草稿无法读取，已载入示例', true); return readFlow(example) }
}
const draft = restore()
const definitions=ref(draft.variables)
const environment=ref<api.EnvironmentEntry[]>([])
const managingVariables=ref(false)
provide(variableKey,{definitions,environment,manage:()=>managingVariables.value=true})
const name = ref(draft.name)
const nodes = ref<Card[]>(draft.nodes)
const edges = ref<Edge[]>(draft.edges)
const focusId = ref(draft.nodes.find(n => n.data.kind === 'CONDITION')?.id ?? draft.nodes[0]?.id)
const active = computed(() => nodes.value.find(n => n.id === focusId.value))
// Vue Flow can return shallow nodes. Replace the node to invalidate computed
// snapshots and save a field edit even when the user never drags that node.
function editable(field: 'label'|'value'|'modelId'|'agentId') {
  return computed({
    get: () => active.value?.data[field] ?? '',
    set: (value: string) => {
      nodes.value = nodes.value.map(node => node.id === focusId.value ?
        { ...node, data: { ...node.data, [field]: value } } : node)
    },
  })
}
const nodeAgent = editable('agentId')
const selectedAgent = computed(()=>findAgent(nodeAgent.value))
function saveAsAgent() {
  const node=active.value?.data
  if (!node) return
  agentPanel.value={seed:{name:node.label,modelId:node.modelId,systemPrompt:node.value,enabled:true,
    mcpTools:node.mcpTools ?? [],skillIds:node.skillIds ?? []}}
}
function toolLabel(tool:ToolRef) {
  const s=servers.value.find(s=>s.id===tool.serverId)
  return (s?.name ?? '服务缺失')+' / '+tool.name+
    (s?.enabled && s.tools.some(t=>t.name===tool.name) ? '' : ' · 已失效')
}
function skillLabel(id:string) {
  const skill=skills.value.find(s=>s.id===id)
  return skill ? skill.name+(skill.enabled?'':' · 已停用') : 'Skill 缺失'
}
const nodeModel = editable('modelId')
function setAccess(change:{config?:Options;mcpTools?:ToolRef[];skillIds?:string[];assignments?:Assignment[];value?:string}) {
  nodes.value = nodes.value.map(n => n.id === focusId.value ? {...n,data:{...n.data,...change}} : n)
}
const nodeLabel = editable('label')
const nodeValue = editable('value')
const panel = ref<'settings'|'test'>('settings')
const input = ref('广州 3 号机组停机，备用设备可用。')
const mode = ref('')
const busy = ref(false)
const result = ref<Result>()
const file = ref<HTMLInputElement>()
const canvas = ref<HTMLElement>()
const { fitView, zoomIn, zoomOut, screenToFlowPosition } = setupVueFlow<Card, Edge>()
const fitOptions = { padding: 0.14, maxZoom: 1.15 }
const flow = computed(() => writeFlow(name.value, nodes.value, edges.value,definitions.value))
const sources=computed(()=>upstream(flow.value,focusId.value))
const mapping=computed({
  get:()=>active.value?.data.config?.input ?? '',
  set:(input:string)=>setAccess({config:{...active.value?.data.config,input}}),
})
const waiting=computed(()=>result.value?.steps.find(s=>s.status==='WAITING'))
const reply=ref('')
async function continueRun(answer:string) {
  if (!waiting.value || !result.value || busy.value) return
  busy.value=true
  const key=editKey.value
  try {
    const response=await api.resumeRun(result.value.runId,waiting.value.id,answer)
    if(key===editKey.value) result.value=response
    reply.value=''
  } catch(e) {notice((e as Error).message,true)}
  finally {busy.value=false}
}
const json = computed(() => JSON.stringify(flow.value))
const executed = computed(() => result.value?.steps.filter(step=>step.status==='SUCCEEDED').map(step => step.id) ?? [])
const saved = ref(true)
const editKey = computed(() => JSON.stringify([flow.value.variables,flow.value.nodes.map(n => [n.id,n.label,n.value,n.type,n.agentId,n.modelId,n.mcpTools,n.skillIds,n.config,n.assignments]),
  flow.value.edges, input.value]))
watch(editKey, () => { result.value = undefined; message.value = '' })
const dirty = computed(() => base.value ? json.value !== base.value.baseline : json.value !== example)
watch([json, base], () => {
  try {
    localStorage.setItem(storageKey, JSON.stringify({ workflow: flow.value, base: base.value }))
    saved.value = true
  }
  catch { saved.value = false }
})
onMounted(async () => {
  try {
    await Promise.all([
      api.runtime().then(r=>mode.value=r.mode),
      api.environment().then(items=>environment.value=items),
      api.models().then(items=>models.value=items),
      api.mcpServers().then(items=>servers.value=items),
      api.skills().then(items=>skills.value=items),
      api.agents().then(items=>agents.value=items),
    ])
  }
  catch { notice('后端未连接，仍可编辑和导出', true) }
})
function select(id: string) {
  focusId.value = id
  panel.value = 'settings'
}
function available(kind: Kind) {
  return !['START','END'].includes(kind) || !nodes.value.some(n => n.data.kind === kind)
}
function insert(kind: Kind, event?: DragEvent) {
  if (!kinds.includes(kind) || !available(kind) || !canvas.value || busy.value) return
  if (nodes.value.length >= 32) return notice('最多 32 个节点', true)
  const box = canvas.value.getBoundingClientRect()
  const pos = screenToFlowPosition({x: event?.clientX ?? box.left + box.width/2,
    y: event?.clientY ?? box.top + box.height/2})
  const id = 'n' + crypto.randomUUID().slice(0, 8)
  const x = Math.round(pos.x - 118)
  let y = Math.round(pos.y - 40)
  if (!event) {
    while (nodes.value.some(n => Math.abs(n.position.x-x)<238 && Math.abs(n.position.y-y)<96)) y += 100
  }
  nodes.value = [...nodes.value, { id, type: 'card', position: {x, y},
    data: { kind, label: catalog[kind].title, value: catalog[kind].initial, config:{...catalog[kind].config} } }]
  select(id)
  if (!event) nextTick(() => fitView(fitOptions))
}
function connect(c: Connection) {
  if (c.source === c.target) return notice('不能连接节点自身', true)
  const edge = connection({ source:c.source, target:c.target, branch:c.sourceHandle || undefined })
  edges.value = [...edges.value.filter(e => e.source !== edge.source || e.sourceHandle !== edge.sourceHandle), edge]
}
function removeNode() {
  const id = focusId.value
  nodes.value = nodes.value.filter(n => n.id !== id)
  edges.value = edges.value.filter(e => e.source !== id && e.target !== id)
  focusId.value = ''
}
async function replace(raw: string, warning = '', focus?:string) {
  const incoming = readFlow(raw)
  if ((dirty.value || warning || view.value==='editor') && !await ask({
    title:'替换当前画布？', action:'确认替换', danger:dirty.value,
    message:warning + '将打开「'+incoming.name+'」。如需保留当前画布，请先取消并导出草稿。'
  })) return
  base.value = undefined
  go('editor')
  applyCanvas(incoming)
  if (focus) select(focus)
}
function bind(snapshot: api.Snapshot, loadCanvas: boolean) {
  const incoming = readFlow(JSON.stringify(snapshot.workflow))
  if (loadCanvas) applyCanvas(incoming)
  base.value = { id: snapshot.id, revision: snapshot.revision,
    baseline: JSON.stringify(writeFlow(incoming.name, incoming.nodes, incoming.edges,incoming.variables)) }
  versionPanel.value = undefined
  nextTick(() => notice((loadCanvas ? '已打开 V' : '已保存 V') + snapshot.revision))
}
function applyCanvas(incoming: ReturnType<typeof readFlow>) {
  definitions.value=incoming.variables
  nodes.value = incoming.nodes
  edges.value = incoming.edges
  name.value = incoming.name
  result.value = undefined
  select(incoming.nodes[0]?.id ?? '')
  nextTick(() => fitView(fitOptions))
}
async function importFile() {
  const item = file.value?.files?.[0]
  if (!item) return
  try {
    if (item.size > 1024 * 1024) throw new Error('文件不能超过 1 MB')
    const raw = await item.text()
    const data = JSON.parse(raw)
    if (data?.config || data?.nodes?.[0]?.position) {
      await replace(JSON.stringify(migrateAdmin(raw)),
        '仅迁移 Admin 开始、大模型、结束节点的位置、名称、连线与系统提示词。模型、变量、用户模板和输出映射不会迁移，请重新核对。\n')
    } else {
      await replace(raw)
    }
  } catch (e) { notice('导入失败 · ' + (e as Error).message, true) }
  finally { if (file.value) file.value.value = '' }
}
function createWorkflow(withAgent=false) {
  replace(JSON.stringify({
    version:1, name:withAgent?'智能体对话':'新工作流',
    nodes: [
      {id:'start', type:'START', label:'开始', value:'', x:0, y:0},
      ...(withAgent ? [{id:'assistant', type:'AGENT', label:'智能体', value:'你是一位乐于助人的助手。', x:0, y:180}] : []),
      {id:'end', type:'END', label:'结束', value:'', x:0, y:360},
    ],
    edges: withAgent ? [{source:'start',target:'assistant'},{source:'assistant',target:'end'}] : [{source:'start', target:'end'}],
  }), '', withAgent ? 'assistant' : undefined)
}
function download() {
  const link = document.createElement('a')
  link.download = (name.value || 'workflow') + '.json'
  link.href = URL.createObjectURL(new Blob([JSON.stringify(flow.value, null, 2)], {type:'application/json'}))
  link.click()
  setTimeout(() => URL.revokeObjectURL(link.href), 1000)
}
async function submit(run: boolean) {
  if (busy.value) return
  busy.value = true
  message.value = ''
  const key = editKey.value
  try {
    if (run) {
      panel.value = 'test'
      result.value = undefined
      const info = await api.runtime()
      mode.value = info.mode
      if (flow.value.nodes.some(n=>n.agentId)) agents.value=await api.agents()
      const response = await api.execute(flow.value, input.value, base.value?.id)
      if (key === editKey.value) result.value = response
      else notice('画布已变更，请重新运行')
    } else {
      await api.validate(flow.value)
      notice('校验通过 · Graph Core 编译成功')
    }
  } catch (e) { notice((e as Error).message, true) }
  finally { busy.value = false }
}
</script>

<template>
  <div class="workbench" :class="{collapsed}">
    <aside class="side-menu">
      <div class="identity"><span class="logo"><GraphLogo/></span><strong>Agent Graph</strong></div>
      <div role="navigation" aria-label="主菜单">
        <button v-for="item in menus" :key="item.id" :title="item.title" :aria-label="item.title"
          :aria-current="(view==='editor'?'flows':view)===item.id?'page':undefined"
          :disabled="busy" @click="go(item.id)">
          <component :is="item.icon"/><span>{{item.title}}</span>
        </button>
      </div>
      <button v-if="view!=='editor'" class="resume" aria-label="返回画布" :title="'返回画布 · '+name" @click="backToEditor">
        <GraphLogo/><span>返回画布<small>{{name}}</small></span>
      </button>
      <div class="menu-bottom">
        <button class="collapse" :aria-label="collapsed?'展开菜单':'收起菜单'" @click="collapsed=!collapsed">
          <PanelLeftOpen v-if="collapsed"/><PanelLeftClose v-else/><span>收起菜单</span>
        </button>
        <div class="profile">
          <span>{{user[0]?.toUpperCase()}}</span><b>{{user}}</b>
          <button title="退出登录" aria-label="退出登录" @click="$emit('logout')"><LogOut/></button>
        </div>
      </div>
    </aside>
    <div class="work-area">
  <WorkflowLibrary v-if="view==='flows'" :dirty="dirty" :base="base"
    @create="createWorkflow" @sample="replace($event==='approval'?JSON.stringify(approval):example)"
    @loaded="bind($event,true);backToEditor()" @archived="id=>{if(base?.id===id) base=undefined}"/>
  <AgentPanel v-if="view==='agents'||agentPanel" v-bind="agentPanel ?? {}" :popup="!!agentPanel"
    :selectable="!!agentPanel&&!agentPanel.editId&&!agentPanel.seed" :agents="agents" :models="models" :mode="mode"
    :servers="servers" :skills="skills" @manage="manage" @updated="agents=$event;result=undefined"
    @use="nodeAgent=$event" @close="agentPanel=undefined"/>
  <SkillPanel v-if="view==='skills'||skillPanel" :popup="skillPanel" :skills="skills" @close="skillPanel=false"
    @updated="skills=$event;result=undefined"/>
  <McpPanel v-if="view==='mcp'||mcpPanel" :popup="mcpPanel" :servers="servers" @close="mcpPanel=false"
    @updated="servers=$event;result=undefined"/>
  <ModelPanel v-if="view==='models'||modelPanel" :popup="modelPanel" :models="models" @close="modelPanel=false"
    @updated="models=$event;result=undefined"/>
  <ChatRoom v-if="view==='chat'" :models="models" v-model:agents="agents" :workflow="flow" :base="base" :dirty="dirty"
    @saved="bind($event,false)" @editor="backToEditor"
    @open="bind($event,true);backToEditor()"/>
  <div v-if="view==='editor'" class="editor">
  <header>
    <button title="返回工作流库" aria-label="返回工作流库" :disabled="busy" @click="go('flows')"><ArrowLeft/></button>
    <label class="name"><input v-model="name" maxlength="80" aria-label="工作流名称" /><Pencil :size="14" /></label>
    <span class="save" v-if="!saved">本地保存失败，请导出</span>
    <span class="save" v-else-if="!base"><Check :size="14"/>本地草稿</span>
    <button v-if="base" class="history" title="版本历史" @click="versionPanel='history'" :disabled="busy">
      <History/> V{{base.revision}}{{dirty ? ' · 已修改' : ''}}
    </button>
    <div class="actions">
      <button title="变量管理" :disabled="busy" @click="managingVariables=true"><Variable/>变量管理</button>
      <button title="发起对话" class="chat-entry" @click="go('chat')" :disabled="busy"><MessagesSquare/>发起对话</button>
      <button class="save-version" title="保存版本" @click="versionPanel='save'" :disabled="busy"><Save/>保存版本</button>
      <input hidden type="file" accept=".json" ref="file" @change="importFile" />
      <button title="导入 JSON" @click="file?.click()" :disabled="busy"><Upload/>导入</button>
      <button title="导出 JSON" @click="download"><Download/>导出</button>
      <button class="outline" @click="submit(false)" :disabled="busy"><CircleCheck/>校验</button>
      <button class="primary" @click="submit(true)" :disabled="busy"><Play/>{{busy ? '请稍候' : '运行'}}</button>
    </div>
  </header>
  <VariableManager v-if="managingVariables" :flow="flow" @close="managingVariables=false"/>
  <VersionPanel v-if="versionPanel" :view="versionPanel" :workflow="flow" :base="base" :dirty="dirty"
    @close="versionPanel=undefined" @loaded="bind($event, true)" @saved="bind($event, false)"/>
  <main>
    <aside class="library">
      <h2><LayoutGrid/>节点库<button class="new" title="新建工作流" @click="createWorkflow()" :disabled="busy"><Plus/>新建</button></h2>
      <input v-model="search" type="search" class="node-search" aria-label="搜索节点" placeholder="搜索节点或功能"/>
      <button class="sample-link" @click="replace(JSON.stringify(approval))" :disabled="busy"><GraphLogo/>工单审核示例</button>
      <button class="sample-link" @click="replace(JSON.stringify(variableSample))" :disabled="busy"><Variable/>城市记忆示例</button>
      <p v-if="!matches.length">没有匹配的节点</p>
      <section v-for="group in matches" :key="group.title" class="node-group">
      <h3>{{group.title}}<small>{{group.items.length}}</small></h3>
      <button v-for="kind in group.items" :key="kind" :class="['item',kind]" :draggable="available(kind)"
        :disabled="!available(kind) || busy" @dragstart="$event.dataTransfer?.setData('text/plain',kind)"
        @click="insert(kind)">
        <span class="icon"><component :is="catalog[kind].icon"/></span>
        <span>{{catalog[kind].title}}<small>{{catalog[kind].desc}}</small></span>
        <GripVertical v-if="available(kind)" class="grip"/><Check v-else class="grip"/>
      </button>
      </section>
      <div class="help">
        <h3>连线操作</h3>
        <p>从底部端口拖到目标节点顶部。重新连线会替换原路径。</p>
        <p>选中连线或节点后按 Delete 删除。</p>
        <button @click="replace(example)" :disabled="busy"><RotateCcw/>恢复示例</button>
      </div>
    </aside>
    <section class="canvas" ref="canvas" @dragover.prevent
      @drop.prevent="insert($event.dataTransfer?.getData('text/plain') as Kind, $event)">
      <VueFlow v-model:nodes="nodes" v-model:edges="edges" fit-view :fit-view-options="fitOptions"
        :min-zoom="0.15" :max-zoom="2" :delete-key-code="(versionPanel || agentPanel || modelPanel || mcpPanel || skillPanel) ? null : ['Delete','Backspace']"
        @connect="connect" @node-click="select($event.node.id)" @pane-click="focusId=''">
        <Background :gap="20" :size="1.1" color="#c8d0dc"/>
        <template #node-card="{id,data}">
          <div :class="['card',data.kind, {active:id===focusId, done:executed.includes(id)}]">
            <Handle v-if="data.kind!=='START'" type="target" :position="Position.Top" />
            <div class="card-title">
              <span class="icon"><component :is="catalog[data.kind].icon" /></span>
              <b>{{data.label || '未命名'}}</b>
              <CircleCheck v-if="executed.includes(id)" class="completed"/>
              <span v-else class="kind">{{catalog[data.kind].title}}</span>
            </div>
            <div class="summary">{{ data.kind==='CONDITION' ? '条件 · '+data.value :
              data.kind==='ASSIGN' ? (data.assignments?.length ? data.assignments.map(a=>a.target).join(' · ') : 'vars.'+data.value) :
              data.kind==='TEMPLATE' ? data.value : ['AGENT','LLM'].includes(data.kind) ? (data.agentId ? agentLabel(data.agentId) +
                (findAgent(data.agentId) ? ' / '+modelLabel(findAgent(data.agentId)?.modelId ?? undefined) : '') : modelLabel(data.modelId)) : catalog[data.kind].desc }}</div>
            <template v-if="branching.includes(data.kind)">
              <div class="branches"><span v-for="(label,i) in ports(data.kind,data.value)" :key="i">{{label}}</span></div>
              <Handle id="yes" type="source" :position="Position.Bottom" style="left:25%"/>
              <Handle id="no" type="source" :position="Position.Bottom" style="left:75%"/>
            </template>
            <Handle v-else-if="data.kind!=='END'" type="source" :position="Position.Bottom"/>
          </div>
        </template>
      </VueFlow>
      <div class="tools">
        <button title="缩小" @click="zoomOut()"><Minus/></button>
        <button title="放大" @click="zoomIn()"><Plus/></button>
        <button title="适应画布" @click="fitView(fitOptions)"><Maximize/></button>
      </div>
      <div v-if="message" class="notice" :class="{error:failure}" role="status">
        {{message}}<button @click="message=''" aria-label="关闭提示">×</button>
      </div>
    </section>
    <aside class="inspector">
      <nav>
        <button :class="{chosen:panel==='settings'}" @click="panel='settings'"><SlidersHorizontal/>节点配置</button>
        <button :class="{chosen:panel==='test'}" @click="panel='test'"><SquareTerminal/>试运行</button>
      </nav>
      <section v-if="panel==='settings' && active" :class="['form', active.data.kind]">
        <div class="identity"><span class="icon"><component :is="catalog[active.data.kind].icon"/></span>
          <h2>{{catalog[active.data.kind].title}}</h2><code>{{active.id}}</code></div>
        <label>节点名称<input v-model="nodeLabel" maxlength="48"/></label>
        <template v-if="active.data.kind==='AGENT'">
          <div class="model-heading">
            <label for="node-agent">使用智能体</label>
            <button @click="agentPanel={}" :disabled="busy"><Bot/>管理智能体</button>
          </div>
          <select id="node-agent" v-model="nodeAgent" :disabled="busy">
            <option value="">独立配置（从资源库选择）</option>
            <option v-if="nodeAgent && !selectedAgent" disabled :value="nodeAgent">智能体缺失 · 请重新选择</option>
            <option v-for="a in agents" :key="a.id" :value="a.id" :disabled="!a.enabled">{{agentLabel(a.id)}}</option>
          </select>
          <template v-if="nodeAgent">
            <p v-if="!selectedAgent?.enabled" class="model-error">智能体缺失或已停用，请重新选择或启用。</p>
            <div v-if="selectedAgent" class="agent-preview">
              <div class="name-row"><b>{{agentLabel(nodeAgent)}}</b>
                <button @click="agentPanel={editId:nodeAgent}" :disabled="busy"><Pencil/>编辑</button>
              </div>
              <small>大模型</small>
              <p>{{modelLabel(selectedAgent.modelId ?? undefined)}}</p>
              <p v-if="!selectedAgent.modelId && mode==='demo'" class="model-error">仅回显输入，请编辑智能体并选择模型。</p>
              <small>系统提示词</small>
              <p class="agent-prompt">{{selectedAgent.systemPrompt}}</p>
              <small>MCP 工具 · {{selectedAgent.mcpTools.length}}</small>
              <p v-for="t in selectedAgent.mcpTools" :key="t.serverId+t.name">{{toolLabel(t)}}</p>
              <small>Skill · {{selectedAgent.skillIds.length}}</small>
              <p v-for="id in selectedAgent.skillIds" :key="id">{{skillLabel(id)}}</p>
            </div>
            <p>此节点只引用智能体。修改共享配置会影响所有引用它的工作流。</p>
          </template>
          <template v-else>
            <div class="model-heading">
              <label for="node-model">大模型</label>
              <button @click="modelPanel=true" :disabled="busy"><Cpu/>管理模型</button>
            </div>
            <select v-model="nodeModel" id="node-model" :disabled="busy">
              <option value="">{{modelLabel()}}</option>
              <option v-if="nodeModel && !lookup(nodeModel)" disabled :value="nodeModel">模型缺失 · 请重新选择</option>
              <option v-for="m in models" :key="m.id" :value="m.id" :disabled="!m.enabled">
                {{modelLabel(m.id)}} · {{m.modelName}}
              </option>
            </select>
            <p v-if="nodeModel && !lookup(nodeModel)?.enabled" class="model-error">请重新选择可用模型，或在模型管理中启用该配置。</p>
            <p v-else-if="!nodeModel && mode==='demo'">演示模型仅回显上游文本，不加载 Skill 或调用工具。</p>
            <p v-else>此节点使用 OpenAI 兼容接口。</p>
            <VariableField title="系统提示词" v-model="nodeValue" :sources="sources" :rows="5"/>
            <SkillPicker :key="'skills-'+active.id" :skills="skills" :selected="active.data.skillIds ?? []" :disabled="busy"
              @change="setAccess({skillIds:$event})" @manage="skillPanel=true"/>
            <ToolPicker :key="active.id" :servers="servers" :selected="active.data.mcpTools ?? []" :disabled="busy"
              @change="setAccess({mcpTools:$event})" @manage="mcpPanel=true"/>
            <button class="outline save-agent" :disabled="busy" @click="saveAsAgent"><Save/>另存为智能体</button>
          </template>
        </template>
        <NodeSettings v-else :key="active.id+'-'+active.data.kind" :data="active.data" :sources="sources"
          :servers="servers" :models="models" :mode="mode" v-model:value="nodeValue" v-model:model="nodeModel"
          @manage="manage" @configure="setAccess({config:$event})" @tools="setAccess({mcpTools:$event})"
          @assign="setAccess({assignments:$event,value:$event.length?'':'result'})"/>
        <VariableField v-if="active.data.kind!=='START'" :key="'map-'+active.id" :sources="sources"
          :title="active.data.kind==='END'?'最终输出':'节点输入'" v-model="mapping" placeholder="默认使用上一节点输出"/>
        <p v-if="active.data.kind==='START'">接收本轮原始输入。可在后续节点的变量菜单中引用。</p>
        <template v-if="branching.includes(active.data.kind)">
          <h3>分支去向</h3>
          <div v-for="(b,i) in ['yes','no']" :key="b" class="route">
            <b>{{ ports(active.data.kind,nodeValue)[i] }}</b>
            {{ nodes.find(n=>n.id===edges.find(e=>e.source===active?.id && e.sourceHandle===b)?.target)?.data.label || '未连接' }}
          </div>
        </template>
        <button class="danger" @click="removeNode" :disabled="busy"><Trash2/>删除节点</button>
      </section>
      <div v-else-if="panel==='settings'" class="form"><p>选择画布上的节点，修改名称与参数。</p></div>
      <section v-else class="form test">
        <label>运行输入<textarea v-model="input" rows="4" maxlength="8000" :disabled="busy"/></label>
        <button class="primary" @click="submit(true)" :disabled="busy"><Zap/>{{busy?'执行中…':'运行工作流'}}</button>
        <p v-if="mode==='demo' && !externalAccess(flow,mode,agents)">本地演示模型只回显输入，不访问外部服务。</p>
        <template v-if="result">
          <h3>{{waiting?'等待处理':'输出结果'}}</h3>
          <div class="output">{{result.output}}</div>
          <VariableTrace v-if="result.steps.some(s=>s.changes?.length)" :steps="result.steps"/>
          <p v-if="waiting">试运行暂停最多 15 分钟，长期等待请使用「对话」。</p>
          <div v-if="waiting?.type==='APPROVAL'" class="decisions">
            <button class="primary" @click="continueRun('yes')" :disabled="busy">通过</button>
            <button class="outline" @click="continueRun('no')" :disabled="busy">驳回</button>
          </div>
          <div v-else-if="waiting">
            <label>补充内容<textarea v-model="reply" maxlength="8000"/></label>
            <button class="primary" @click="continueRun(reply)" :disabled="busy||!reply.trim()">继续执行</button>
          </div>
          <h3><ListChecks/>执行轨迹 <small>{{result.elapsedMs}} ms</small></h3>
          <details v-for="step in result.steps" :key="step.id">
            <summary><span>{{step.label}} {{step.branch==='yes'?'· 是':step.branch==='no'?'· 否':''}}</span>
              <small>{{step.elapsedMs}} ms</small></summary>
            <p v-if="step.agent">智能体 · {{step.agent}}</p>
            <p v-if="step.model">模型 · {{step.model}}</p>
            <p v-for="(load,i) in step.skillLoads" :key="'skill-'+i">Skill · {{load.name}} v{{load.version+1}} / {{load.path}} · {{load.status==='SUCCEEDED'?'已加载':'失败'}}</p>
            <p v-for="(call,i) in step.toolCalls" :key="i">MCP · {{call.server}} / {{call.tool}} · {{call.status==='SUCCEEDED'?'成功':'失败'}} · {{call.elapsedMs}} ms</p>
            <p>{{catalog[step.type].title}} · {{step.id}} · {{step.status}}</p>
            <b>输入</b><p>{{step.input}}</p>
            <b>输出</b><p>{{step.output}}</p>
          </details>
          <p class="runid">{{result.runId}}</p>
        </template>
      </section>
    </aside>
  </main>
  <footer><span :class="{online:mode}"></span>{{!mode?'后端未连接':usesModel(flow,mode,agents)?'OpenAI 兼容模型':externalAccess(flow,mode,agents)?'含外部调用或子流程':'本地运行'}}
    <i></i>{{nodes.length}} 个节点 · {{edges.length}} 条连线
    <span class="engine">SAA Graph Core &nbsp; / &nbsp; AgentScope 2</span></footer>
  </div>
    </div>
  </div>
</template>
