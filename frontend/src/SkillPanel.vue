<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { BookOpen, Pencil, Plus, Power, Trash2, Upload } from '@lucide/vue'
import ResourcePanel from './ResourcePanel.vue'
import * as api from './api'
import { useConfirmation } from './confirmation'

const ask = useConfirmation()

const props = defineProps<{popup?:boolean;skills:api.Skill[]}>()
const emit = defineEmits<{close:[]; updated:[skills:api.Skill[]]}>()
const upload = ref<HTMLInputElement>()
const draft = ref<api.SkillEdit>()
const original = ref<api.Skill>()
const initial = ref('')
const file = ref('SKILL.md')
const busy = ref(false)
const error = ref('')
const message = ref('')
const query = ref('')
const results = computed(()=>props.skills.filter(s=>(s.name+' '+s.description).toLowerCase().includes(query.value.toLowerCase())))
const content = computed({
  get:()=>file.value==='SKILL.md' ? draft.value?.markdown ?? '' : draft.value?.resources[file.value] ?? '',
  set:(value:string)=>{
    if (!draft.value) return
    if (file.value==='SKILL.md') draft.value.markdown=value
    else draft.value.resources[file.value]=value
  },
})
function clear() {
  error.value = message.value = ''
}
async function perform(action:()=>Promise<void>) {
  if (busy.value) return
  clear()
  busy.value = true
  try { await action() }
  catch(e) { error.value=(e as Error).message }
  finally { busy.value=false }
}
async function reload() { emit('updated',await api.skills()) }
function start(skill?:api.Skill) {
  perform(async ()=>{
    const data = skill ? await api.skillDetail(skill.id) : undefined
    original.value = data?.skill
    file.value = 'SKILL.md'
    draft.value = {
      markdown:data?.markdown ?? '---\nname: \ndescription: \n---\n\n# 操作步骤\n\n1. ',
      resources:data?.resources ?? {}, enabled:data?.skill.enabled ?? true,expectedVersion:data?.skill.version,
    }
    initial.value=JSON.stringify(draft.value)
  })
}
async function leave() {
  if (busy.value) return
  if (draft.value && JSON.stringify(draft.value)!==initial.value && !await ask({
    title:'放弃修改？', action:'放弃修改', danger:true,
    message:'关闭编辑后，尚未保存的修改将丢失。'
  })) return
  clear()
  draft.value=undefined
}
function save() {
  if (!draft.value) return
  perform(async ()=>{
    const s = await api.saveSkill(draft.value!,original.value?.id)
    draft.value=undefined
    query.value=''
    message.value='已保存「'+s.name+'」'
    await reload()
  })
}
function loadFiles() {
  const files=Array.from(upload.value?.files ?? [])
  if (!files.length) return
  upload.value!.value=''
  perform(async ()=>{
    if (files.length>20 || files.reduce((sum,f)=>sum+f.size,0)>1024*1024)
      throw new Error('一次最多上传 20 个文件，合计不超过 1 MiB')
    const saved=await api.importSkills(files)
    query.value=''
    message.value='已导入 '+saved.length+' 个 Skill'
    await reload()
  })
}
async function toggle(s:api.Skill) {
  if (s.enabled && !await ask({
    title:'停用 Skill？', action:'确认停用', danger:true,
    message:'停用「'+s.name+'」后，引用它的工作流将无法运行。'
  })) return
  perform(async ()=>{await api.enableSkill(s); await reload()})
}
async function remove(s:api.Skill) {
  if (!await ask({
    title:'删除 Skill？', action:'确认删除', danger:true,
    message:'将永久删除「'+s.name+'」及其参考文件。'
  })) return
  perform(async ()=>{await api.deleteSkill(s); await reload()})
}
onMounted(()=>{perform(reload)})
</script>

<template>
  <ResourcePanel class="skill-collection" title="Skill 管理" description="导入或编写 Skill，供智能体按需加载。支持 Markdown 和 ZIP。"
    :icon="BookOpen" :popup="popup" :editing="!!draft" :edit-title="original?'编辑 Skill':'新建 Skill'" :busy="busy"
    :message="message" :error="error" v-model:query="query" :count="results.length" :total="skills.length"
    placeholder="搜索 Skill 或说明" empty="还没有 Skill" @cancel="leave()" @close="emit('close')">
    <template #actions>
      <input hidden type="file" ref="upload" accept=".md,.zip" multiple @change="loadFiles"/>
      <button class="outline" @click="upload?.click()" :disabled="busy"><Upload/>导入 Skill</button>
      <button class="primary" @click="start()" :disabled="busy"><Plus/>新建 Skill</button>
    </template>
    <template #hint>点击「导入 Skill」或「新建 Skill」，再为智能体勾选所需能力。</template>
    <template #form>
      <form v-if="draft" @submit.prevent="save">
        <fieldset :disabled="busy">
          <p>在开头两行 --- 之间填写名称 name 和用途 description，下方用 Markdown 编写操作说明。</p>
          <label v-if="Object.keys(draft.resources).length">编辑文件
            <select v-model="file"><option>SKILL.md</option>
              <option v-for="path in Object.keys(draft.resources)" :key="path">{{path}}</option>
            </select>
          </label>
          <label>{{file}}<textarea v-model="content" :aria-label="file" :required="file==='SKILL.md'" spellcheck="false"/></label>
          <label class="check"><input v-model="draft.enabled" type="checkbox"/>启用 Skill</label>
          <p>请勿填写密钥。模型可按需读取正文和参考文件，系统不会执行包内脚本。</p>
          <p v-if="original" class="warn">修改将在下次运行时生效，包括旧版本流程和已有会话。</p>
        </fieldset>
        <div class="end">
          <button type="button" :disabled="busy" @click="leave()">取消</button>
          <button class="primary" :disabled="busy" type="submit">保存 Skill</button>
        </div>
      </form>
    </template>
    <article v-for="s in results" :key="s.id">
      <div class="name-row"><i class="tile-icon"><BookOpen/></i><b>{{s.name}}</b><span class="state" :class="{on:s.enabled}">{{s.enabled?'已启用':'已停用'}}</span></div>
      <p>{{s.description}}</p>
      <small>v{{s.version+1}} · SKILL.md{{s.resourceCount?' + '+s.resourceCount+' 个参考文件':''}}</small>
      <div class="tools-row">
        <button :disabled="busy" @click="start(s)"><Pencil/>编辑</button>
        <button :disabled="busy" @click="toggle(s)"><Power/>{{s.enabled?'停用':'启用'}}</button>
        <button :disabled="busy" @click="remove(s)"><Trash2/>删除</button>
      </div>
    </article>
  </ResourcePanel>
</template>

<style scoped src="./config-dialog.css"></style>
<style scoped>
textarea,select { display:block; margin-top:7px; width:100%; border:1px solid #cdd8df; border-radius:9px; padding:10px; background:white; color:inherit; font-weight:400 }
textarea { height:35dvh; min-height:160px; resize:vertical; line-height:1.65; font:14px/1.65 ui-monospace,monospace; tab-size:2 }
small { display:block; margin-top:9px }
</style>
