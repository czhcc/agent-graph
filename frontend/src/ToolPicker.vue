<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { Plug, X } from '@lucide/vue'
import type { McpServer } from './api'
import type { ToolRef } from './workflow'

const props = defineProps<{servers:McpServer[]; selected:ToolRef[]; disabled:boolean}>()
const emit = defineEmits<{manage:[];change:[tools:ToolRef[]]}>()
const query = ref('')
const serviceId = ref('')
const available = computed(()=>props.servers.filter(s=>s.enabled))
watch(available, items=>{
  if (!items.some(s=>s.id===serviceId.value)) serviceId.value=''
})
const groups = computed(() => {
  const q = query.value.toLowerCase()
  return available.value.filter(s=>!serviceId.value || serviceId.value===s.id).map(s=>({
    id:s.id,name:s.name,count:props.selected.filter(t=>t.serverId===s.id).length,
    tools:s.tools.filter(t=>[s.name,t.name,t.description].some(v=>v.toLowerCase().includes(q))),
  })).filter(s=>s.tools.length)
})
const unavailable = computed(() => props.selected.filter(ref => !props.servers.some(s=>
  s.enabled && s.id===ref.serverId && s.tools.some(t=>t.name===ref.name))))
function selectedTool(serverId:string,name:string) {
  return props.selected.some(t=>t.serverId===serverId && t.name===name)
}
function toggle(serverId:string,name:string) {
  emit('change',selectedTool(serverId,name) ?
    props.selected.filter(t=>t.serverId!==serverId||t.name!==name) : [...props.selected,{serverId,name}])
}
</script>

<template>
  <div class="model-heading">
    <h3>MCP 工具 · {{selected.length}}</h3>
    <button type="button" @click="emit('manage')" :disabled="disabled"><Plug/>管理服务</button>
  </div>
  <p>智能体仅可调用已勾选的工具。</p>
  <button type="button" v-for="t in unavailable" :key="t.serverId+t.name" class="missing" :disabled="disabled"
    @click="toggle(t.serverId,t.name)">已失效 · {{servers.find(s=>s.id===t.serverId)?.name||t.serverId.slice(0,8)}} / {{t.name}} <X/></button>
  <select v-if="available.length" v-model="serviceId" aria-label="筛选 MCP 服务">
    <option value="">全部 MCP 服务</option>
    <option v-for="s in available" :key="s.id" :value="s.id">{{s.name}} · {{s.tools.length}} 个工具</option>
  </select>
  <input v-if="available.length" v-model.trim="query" type="search" aria-label="查找工具" placeholder="搜索服务、工具名或说明"/>
  <div class="picker">
    <details v-for="s in groups" :key="s.id" open>
      <summary>{{s.name}}<small>已选 {{s.count}}</small></summary>
      <label v-for="tool in s.tools" :key="tool.name">
        <input type="checkbox" :checked="selectedTool(s.id,tool.name)" :aria-label="s.name+' / '+tool.name"
          :disabled="disabled || (selected.length>=128&&!selectedTool(s.id,tool.name))" @change="toggle(s.id,tool.name)"/>
        <span>{{tool.name}}<small :title="tool.description">{{tool.description}}</small></span>
      </label>
    </details>
    <p v-if="!groups.length">{{query?'没有匹配的工具':'暂无可用工具，请添加服务并获取工具列表。'}}</p>
  </div>
</template>

<style scoped>
.model-heading h3 { border:0; margin:0; padding:0 }
.picker { max-height:330px; overflow:auto; margin-top:8px; overflow-wrap:anywhere }
.picker details { margin-bottom:6px; border:1px solid var(--line); border-radius:8px }
.picker summary { background:#f4f7fa; padding:9px; font-weight:600 }
.picker label { display:flex; gap:9px; padding:9px; font-weight:500; margin:0; cursor:pointer }
.picker label:hover { background:var(--soft) }
.picker input[type=checkbox] { flex:none; width:15px; height:15px; margin:2px 0; accent-color:var(--teal) }
.picker label small { display:-webkit-box; -webkit-line-clamp:2; -webkit-box-orient:vertical; overflow:hidden; margin-top:3px }
.missing { color:#ae3645; font-size:12px; white-space:normal; overflow-wrap:anywhere; text-align:left }
.missing svg { flex:none }
</style>
