<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { Cpu, Pencil, Plus, Power, Trash2, Zap } from '@lucide/vue'
import ResourcePanel from './ResourcePanel.vue'
import * as api from './api'
import { useConfirmation } from './confirmation'

const ask = useConfirmation()

const props=defineProps<{popup?:boolean;models:api.ModelProfile[]}>()
const emit = defineEmits<{close:[];updated:[models:api.ModelProfile[]]}>()
const edit = ref<api.ModelEdit>()
const original = ref<api.ModelProfile>()
const busy = ref(false)
const testing = ref('')
const error = ref('')
const success = ref('')
const query=ref('')
const results=computed(()=>props.models.filter(s=>[s.name,s.modelName,s.baseUrl].join(' ').toLowerCase().includes(query.value.toLowerCase())))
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
    query.value=''
    success.value = '已保存「'+saved.name+'」'
    await reload()
  })
}
async function toggle(item:api.ModelProfile) {
  if (item.enabled && !await ask({
    title:'停用模型？', action:'确认停用', danger:true,
    message:'停用「'+item.name+'」后，引用它的工作流将无法运行。'
  })) return
  perform(async () => {
    await api.saveModel({...draft(item),enabled:!item.enabled},item.id)
    await reload()
  })
}
async function remove(item:api.ModelProfile) {
  if (!await ask({
    title:'删除模型？', action:'确认删除', danger:true,
    message:'将永久删除「'+item.name+'」及其已保存的密钥。'
  })) return
  perform(async () => { await api.deleteModel(item); await reload() })
}
function test(item:api.ModelProfile) {
  perform(async () => {
    testing.value = item.id
    const result = await api.testModel(item.id)
    success.value = item.name+' 连接成功 · '+result.elapsedMs+' ms'
  })
}
onMounted(() => {  perform(reload) })
</script>

<template>
  <ResourcePanel class="model-collection" title="模型管理" description="管理 OpenAI 兼容模型，在智能体或工作流节点中选择使用。"
    :icon="Cpu" :popup="popup" :editing="!!edit" :edit-title="original?'编辑模型':'新增模型'" :busy="busy"
    :message="success" :error="error" v-model:query="query" :count="results.length" :total="models.length"
    placeholder="搜索模型名称或 ID" empty="还没有模型配置" @cancel="back()" @close="emit('close')">
    <template #actions>
      <button class="primary" :disabled="busy" @click="start()"><Plus/>新增模型</button>
    </template>
    <template #hint>添加模型并测试连接，然后在智能体中选择它。</template>
    <template #form>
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
    </template>
    <article v-for="item in results" :key="item.id">
      <div class="name-row"><i class="tile-icon"><Cpu/></i><b>{{item.name}}</b><span class="state" :class="{on:item.enabled}">{{item.enabled?'已启用':'已停用'}}</span></div>
      <p class="model-code">{{item.modelName}}</p><p>{{item.baseUrl}}</p>
      <div class="tools-row">
        <button @click="test(item)" :disabled="busy||!item.enabled"><Zap/>{{testing===item.id?'测试中…':'测试连接'}}</button>
        <button @click="start(item)" :disabled="busy"><Pencil/>编辑</button>
        <button @click="toggle(item)" :disabled="busy"><Power/>{{item.enabled?'停用':'启用'}}</button>
        <button @click="remove(item)" :disabled="busy"><Trash2/>删除</button>
      </div>
    </article>
  </ResourcePanel>
</template>

<style scoped src="./config-dialog.css"></style>
