<script setup lang="ts">
import { ref, computed, onMounted, watch } from 'vue'
import * as api from './api'
import type { Data, Options, ToolRef, Workflow } from './workflow'
import VariableField from './VariableField.vue'
import AssignmentEditor from './AssignmentEditor.vue'
import type { Assignment } from './workflow'
import { useVariables } from './variableContext'
const {environment}=useVariables()

const props=defineProps<{data:Data; sources:Workflow['nodes']; servers:api.McpServer[]; models:api.ModelProfile[]; mode:string}>()
const emit=defineEmits<{configure:[config:Options];tools:[tools:ToolRef[]];manage:[kind:'model'|'mcp'];assign:[rules:Assignment[]]}>()
const value=defineModel<string>('value',{required:true})
const model=defineModel<string>('model',{required:true})
const kind=props.data.kind
const repeat=kind==='LOOP'||kind==='ITERATE'
function setting(key:string,fallback='') {
  return computed({
    get:()=>props.data.config?.[key] ?? fallback,
    set:(val:string)=>emit('configure',{...props.data.config,[key]:val}),
  })
}
const op=setting('operator','contains')
const limit=setting('limit',kind==='ITERATE'?'50':'3')
const until=setting('until')
const separator=setting('separator')
const action=setting('mode',kind==='LIST'?'unique':'join')
const method=setting('method','GET')
const url=setting('url')
const bearer=setting('bearer')
const child=setting('workflowId')
const revision=setting('revision')
const choices=ref<api.Entry[]>([])
const versions=ref<(api.Revision&{name:string})[]>([])
const error=ref('')
const tool=computed(()=>{
  const t=props.data.mcpTools?.[0]
  return t ? t.serverId+'/'+t.name : ''
})
const available=computed(()=>props.servers.filter(s=>s.enabled).flatMap(s=>s.tools.map(t=>({
  id:s.id+'/'+t.name,label:s.name+' / '+t.name,ref:{serverId:s.id,name:t.name},schema:t.inputSchema
}))))
const selected=computed(()=>available.value.find(t=>t.id===tool.value))
function chooseTool(event:Event) {
  const found=available.value.find(t=>t.id===(event.target as HTMLSelectElement).value)
  emit('tools',found?[found.ref]:[])
}
function chooseFlow(event:Event) {
  const id=(event.target as HTMLSelectElement).value
  const entry=choices.value.find(f=>f.id===id)
  emit('configure',{...props.data.config,workflowId:id,revision:entry?String(entry.revision):''})
}
onMounted(async()=>{
  if (!repeat && kind!=='SUBFLOW') return
  try {
    for (let i=0;;i++) {
      const page=await api.listWorkflows(false,i)
      choices.value.push(...page.items)
      if (!page.hasNext) break
    }
  } catch(e) {error.value=(e as Error).message}
})
watch(child,async(id,_,cleanup)=>{
  versions.value=[]
  let stale=false
  cleanup(()=>stale=true)
  if (!id) return
  try {
    for (let i=0;;i++) {
      const page=await api.versions(id,i)
      if (stale) return
      versions.value.push(...page.items)
      if (!page.hasNext) break
    }
  } catch(e) {if(!stale) error.value=(e as Error).message}
},{immediate:true})
async function loadFile(e:Event) {
  const el=e.target as HTMLInputElement
  const file=el.files?.[0]
  if (!file) return
  try {
    if (file.size>256000) throw new Error('文件过大')
    const content=await file.text()
    if (content.length>64000 || content.includes('\u0000')) throw new Error('需要不超过 64000 字的 UTF-8 文本')
    value.value=content
    error.value=''
  } catch (e) {error.value=(e as Error).message}
  finally {el.value=''}
}
</script>

<template>
  <template v-if="['LLM','CLASSIFY','EXTRACT'].includes(kind)">
    <div class="model-heading"><b>大模型</b><button @click="emit('manage','model')">管理模型</button></div>
    <select v-model="model" aria-label="大模型">
      <option value="">系统默认{{mode==='demo'?' · 演示模型':''}}</option>
      <option v-if="model&&!models.some(m=>m.id===model)" disabled :value="model">引用缺失</option>
      <option v-for="m in models" :key="m.id" :value="m.id" :disabled="!m.enabled">{{m.name}} · {{m.modelName}}</option>
    </select>
    <VariableField v-if="kind==='LLM'" title="系统提示词" :sources="sources" v-model="value" :rows="5"/>
    <template v-else-if="kind==='CLASSIFY'">
      <label>两个意图（逗号分隔）<input v-model="value"/></label>
      <p>左、右端口分别对应第一个和第二个意图。演示模型根据输入是否包含第一项匹配。</p>
    </template>
    <template v-else>
      <label>字段名称（逗号分隔）<input v-model="value"/></label>
      <p>输出 JSON 对象。演示模型从输入的 JSON 对象中取字段。</p>
    </template>
  </template>
  <template v-if="kind==='CONDITION'">
    <label>比较方式<select v-model="op">
      <option value="contains">包含</option><option value="equals">等于</option><option value="starts">开头是</option>
      <option value="gt">数字大于</option><option value="lt">数字小于</option>
    </select></label>
    <VariableField title="匹配关键词" :sources="sources" v-model="value"/>
  </template>
  <VariableField v-if="['TEMPLATE','OUTPUT','INPUT','APPROVAL','JOIN','AGGREGATE'].includes(kind)"
    :title="kind==='TEMPLATE'?'文本模板':kind==='JOIN'?'汇聚模板（可选）':kind==='AGGREGATE'?'待聚合变量（每行一项）':kind==='APPROVAL'?'审核内容':kind==='INPUT'?'补充提示':'消息内容'"
    :sources="sources" v-model="value" :rows="5"/>
  <p v-if="kind==='TEMPLATE'">使用 <span v-pre>{{input}}</span> 插入上游文本。</p>
  <p v-if="kind==='PARALLEL'">两路同时执行，各经过至少一个直线节点后连到同一汇聚。分支内不支持再分支或等待输入。</p>
  <p v-if="kind==='JOIN'">等待两路完成。模板留空时按 A、B 顺序拼接，输入为两路结果数组。</p>
  <p v-if="kind==='INPUT'">工作流将暂停，以用户补充的内容作为节点输出。</p>
  <p v-if="kind==='APPROVAL'">等待用户选择通过或驳回。原输入传给选中的路径，决定可通过 branch 引用。</p>
  <template v-if="kind==='DOCUMENT'||kind==='KNOWLEDGE'">
    <label>导入 UTF-8 文本<input type="file" accept=".txt,.md,.html,.json,.csv" @change="loadFile"/></label>
    <label>{{kind==='DOCUMENT'?'文档正文（留空使用上游输入）':'知识内容（每行一段）'}}<textarea v-model="value" rows="7" maxlength="64000"/></label>
    <p>导入内容会随流程保存和导出。{{kind==='DOCUMENT'?'支持纯文本、Markdown、HTML 和 JSON 文本。':'按输入关键词匹配，返回命中度最高的段落。'}}</p>
  </template>
  <AssignmentEditor v-if="kind==='ASSIGN'" v-model="value" :rules="data.assignments??[]" :sources="sources"
    @assign="emit('assign',$event)"/>
  <label v-if="kind==='LIST'">处理方式<select v-model="action">
    <option v-for="(name,key) in {unique:'去重',sort:'排序',reverse:'反转',count:'计数',join:'拼接',first:'第一项',last:'最后一项'}" :key="key" :value="key">{{name}}</option>
  </select></label>
  <p v-if="kind==='LIST'||kind==='ITERATE'">输入支持 JSON 数组或每行一项的文本。</p>
  <label v-if="kind==='AGGREGATE'">聚合方式<select v-model="action"><option value="join">拼接非空项</option><option value="first">首个非空项</option></select></label>
  <label v-if="(kind==='JOIN'&&!value)||(['LIST','AGGREGATE'].includes(kind)&&action==='join')">分隔符<input v-model="separator" placeholder="默认换行"/></label>
  <label v-if="repeat||kind==='KNOWLEDGE'">{{kind==='KNOWLEDGE'?'返回段数':'最大次数'}}（1–50）<input v-model="limit" inputmode="numeric"/></label>
  <template v-if="repeat">
    <VariableField title="每轮模板" :sources="sources" :rows="3" v-model="value" locals/>
    <p v-pre>{{index}} 从 1 开始，{{previous}} 为前次结果，{{item}} 为当前项。选择子工作流后，每轮将模板结果传入该流程。</p>
    <VariableField v-if="kind==='LOOP'" title="结果包含时提前退出" :sources="sources" v-model="until" locals/>
  </template>
  <template v-if="repeat||kind==='SUBFLOW'">
    <label>子工作流<select :value="child" @change="chooseFlow">
      <option value="">{{repeat?'仅使用模板':'请选择已保存的流程'}}</option>
      <option v-if="child&&!choices.some(w=>w.id===child)" :value="child">{{child}}</option>
      <option v-for="w in choices" :key="w.id" :value="w.id">{{w.name}} · {{w.id.slice(0,6)}}</option>
    </select></label>
    <label v-if="child">固定版本<select v-model="revision"><option v-for="v in versions" :key="v.revision" :value="String(v.revision)">V{{v.revision}} · {{v.name}}</option></select></label>
    <p>子流程独立运行，返回结束节点输出。需要用户输入或审核的节点请放在主流程。</p>
  </template>
  <template v-if="kind==='MCP'">
    <div class="model-heading"><b>调用工具</b><button @click="emit('manage','mcp')">管理服务</button></div>
    <select :value="tool" aria-label="调用工具" @change="chooseTool">
      <option value="">选择服务和工具</option>
      <option v-if="tool&&!selected" :value="tool" disabled>工具失效</option>
      <option v-for="t in available" :key="t.id" :value="t.id">{{t.label}}</option>
    </select>
    <p v-if="selected">{{JSON.stringify(selected.schema)}}</p>
    <VariableField title="JSON 参数" :sources="sources" v-model="value" :rows="4"/>
    <p>变量写在双引号内。该节点将直接执行工具，无需模型判断。</p>
  </template>
  <template v-if="kind==='HTTP'">
    <label>方法<select v-model="method"><option>GET</option><option>POST</option></select></label>
    <label>请求地址<input v-model="url" placeholder="https://example.org/api"/></label>
    <VariableField :title="method==='POST'?'JSON 请求体':'查询参数（JSON 对象）'" v-model="value" :sources="sources" :rows="4"
      :placeholder="method==='POST'?'留空发送节点输入':'留空不追加查询参数'"/>
    <label>Bearer 凭证<select v-model="bearer">
      <option value="">不使用凭证</option>
      <option v-for="entry in environment.filter(e=>e.sensitive)" :key="entry.name" :value="entry.name">env.{{entry.name}}</option>
      <option v-if="bearer&&!environment.some(e=>e.sensitive&&e.name===bearer)" :value="bearer" disabled>凭证不可用</option>
    </select></label>
    <p>服务端需通过 AGENT_GRAPH_HTTP_ORIGINS 允许目标来源。请勿在地址中填写密钥。</p>
  </template>
  <template v-if="kind==='CODE'">
    <label>SpEL 表达式<textarea v-model="value" rows="3" maxlength="256"/></label>
    <p>支持 #input、#length、#number 和算术、比较、三元表达式。示例 #number * 2 + 1。禁止方法调用和类型访问。</p>
  </template>
  <p v-if="error" role="alert">{{error}}</p>
</template>
