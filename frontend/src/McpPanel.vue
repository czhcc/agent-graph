<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { Pencil, Plug, Plus, Power, RefreshCw, Trash2 } from '@lucide/vue'
import ResourcePanel from './ResourcePanel.vue'
import * as api from './api'
import { useConfirmation } from './confirmation'

const ask = useConfirmation()

const props=defineProps<{popup?:boolean;servers:api.McpServer[]}>()
const emit = defineEmits<{close:[];updated:[servers:api.McpServer[]]}>()
const edit = ref<api.McpEdit>()
const original = ref<api.McpServer>()
const busy = ref(false)
const fetching = ref('')
const error = ref('')
const message = ref('')
const authNames = {NONE:'无认证',BEARER:'Bearer Token',X_API_KEY:'X-API-Key'}
const requiresToken = computed(()=>edit.value?.endpoint!==original.value?.endpoint ||
  edit.value?.transport!==original.value?.transport || edit.value?.authType!==original.value?.authType)

const query=ref('')
const results=computed(()=>props.servers.filter(s=>[s.name,s.endpoint,...s.tools.map(t=>t.name)].join(' ').toLowerCase().includes(query.value.toLowerCase())))
function clear() { error.value = message.value = '' }
async function perform(action:()=>Promise<void>) {
  if (busy.value) return
  busy.value = true
  clear()
  try { await action() }
  catch (e) { error.value = (e as Error).message }
  finally { busy.value = false; fetching.value = '' }
}
async function reload() { emit('updated',await api.mcpServers()) }
function draft(s?:api.McpServer):api.McpEdit {
  return {name:s?.name??'',endpoint:s?.endpoint??'',transport:s?.transport??'STREAMABLE_HTTP',
    authType:s?.authType??'NONE',token:'',enabled:s?.enabled??true,expectedVersion:s?.version}
}
function start(s?:api.McpServer) {
  clear()
  original.value = s
  edit.value = draft(s)
}
function back() {
  clear()
  edit.value = original.value = undefined
}
async function discover(s:api.McpServer) {
  fetching.value = s.id
  const result = await api.refreshMcp(s.id)
  message.value = result.name+' · 已获取 '+result.tools.length+' 个工具'
  await reload()
}
async function save(data:api.McpEdit,id?:string) {
  if (data.authType==='NONE') data.token = ''
  const saved = await api.saveMcp(data,id)
  back()
  query.value=''
  message.value = '已保存「'+saved.name+'」'
  await reload()
  if (saved.enabled && !saved.refreshedAt) await discover(saved)
}
async function toggle(item:api.McpServer) {
  if (item.enabled && !await ask({
    title:'停用 MCP 服务？', action:'确认停用', danger:true,
    message:'停用「'+item.name+'」后，引用它的工作流将无法运行。'
  })) return
  perform(()=>save({...draft(item),enabled:!item.enabled},item.id))
}
async function remove(item:api.McpServer) {
  if (!await ask({
    title:'删除 MCP 服务？', action:'确认删除', danger:true,
    message:'将永久删除「'+item.name+'」及其已保存的凭证。'
  })) return
  perform(async () => {await api.deleteMcp(item);await reload()})
}
onMounted(() => {  perform(reload) })
</script>

<template>
  <ResourcePanel class="mcp-collection" title="MCP 服务" description="连接 MCP 服务并获取工具列表，按智能体授权所需工具。"
    :icon="Plug" :popup="popup" :editing="!!edit" :edit-title="original?'编辑 MCP 服务':'新增 MCP 服务'" :busy="busy"
    :message="message" :error="error" v-model:query="query" :count="results.length" :total="servers.length"
    placeholder="搜索服务或工具名称" empty="还没有 MCP 服务" @cancel="back()" @close="emit('close')">
    <template #actions>
      <button class="primary" :disabled="busy" @click="start()"><Plus/>新增服务</button>
    </template>
    <template #hint>通过 Streamable HTTP 或 SSE 连接可信的 MCP 服务。</template>
    <template #form>
      <form v-if="edit" @submit.prevent="perform(()=>save(edit!,original?.id))" autocomplete="off">
        <fieldset :disabled="busy">
          <div class="pair">
            <label>服务名称<input required maxlength="80" v-model.trim="edit.name" placeholder="例如 设备台账"/></label>
            <label>传输协议<select v-model="edit.transport">
              <option value="STREAMABLE_HTTP">Streamable HTTP</option>
              <option value="SSE">SSE</option>
            </select></label>
          </div>
          <label>服务地址<input required type="url" maxlength="1024" v-model.trim="edit.endpoint"
            :placeholder="edit.transport==='SSE'?'https://example.com/sse':'https://example.com/mcp'"/></label>
          <p>填写完整端点路径。不要在地址中添加凭证或查询参数。</p>
          <p class="warn" v-if="edit.endpoint.startsWith('http:')">HTTP 明文传输凭证和消息，建议仅用于本机测试。</p>
          <label>认证方式<select v-model="edit.authType" @change="edit.token=''">
            <option v-for="(text,value) in authNames" :key="value" :value="value">{{text}}</option>
          </select></label>
          <label v-if="edit.authType!=='NONE'">认证凭证<input type="password" maxlength="4096" autocomplete="new-password"
            v-model.trim="edit.token" :required="requiresToken" :placeholder="requiresToken?'仅填写令牌或密钥，不含前缀':'留空保留原凭证'"/></label>
          <label class="check"><input type="checkbox" v-model="edit.enabled"/>启用服务</label>
          <p>新服务启用后将自动获取工具列表。保存和刷新不会调用业务工具。</p>
        </fieldset>
        <div class="end"><button type="button" :disabled="busy" @click="back">取消</button>
          <button class="primary" :disabled="busy" type="submit">保存服务</button>
        </div>
      </form>
    </template>
    <article v-for="s in results" :key="s.id">
      <div class="name-row"><i class="tile-icon"><Plug/></i><b>{{s.name}}</b><span class="state" :class="{on:s.enabled}">{{s.enabled?'已启用':'已停用'}}</span></div>
      <p>{{s.transport==='SSE'?'SSE':'Streamable HTTP'}} · {{authNames[s.authType]}}</p><p>{{s.endpoint}}</p>
      <details class="tool-list">
        <summary>工具列表（{{s.tools.length}}）<small>{{s.refreshedAt?new Date(s.refreshedAt).toLocaleString('zh-CN'):'未获取'}}</small></summary>
        <p v-if="!s.tools.length">暂无工具</p>
        <details v-for="tool in s.tools" :key="tool.name">
          <summary>{{tool.name}}</summary>
          <p>{{tool.description || '无说明'}}</p>
          <pre>{{JSON.stringify(tool.inputSchema,null,2)}}</pre>
        </details>
      </details>
      <div class="tools-row">
        <button @click="perform(()=>discover(s))" :disabled="busy||!s.enabled"><RefreshCw/>{{fetching===s.id?'获取中…':'刷新工具'}}</button>
        <button @click="start(s)" :disabled="busy"><Pencil/>编辑</button>
        <button @click="toggle(s)" :disabled="busy"><Power/>{{s.enabled?'停用':'启用'}}</button>
        <button @click="remove(s)" :disabled="busy"><Trash2/>删除</button>
      </div>
    </article>
  </ResourcePanel>
</template>

<style scoped src="./config-dialog.css"></style>
<style scoped>
select { display:block; width:100%; padding:10px; border:1px solid #cdd8df; margin-top:7px; border-radius:8px; background:white; color:inherit; font:inherit; font-weight:400 }
details.tool-list { position:static; display:block; background:#f5f8fa; border:0; border-radius:8px; padding:2px 10px; margin:12px 0; box-shadow:none }
.tool-list details { border-top:1px solid var(--line); padding:0 6px }
.tool-list summary { font-weight:600 }
.tool-list pre { background:white; max-height:200px; padding:10px; font-size:12px; white-space:pre-wrap; overflow:auto }
</style>
