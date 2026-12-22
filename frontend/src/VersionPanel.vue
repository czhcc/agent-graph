<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ArrowLeft, ArrowRight, FileClock, History, Save, X } from '@lucide/vue'
import * as api from './api'
import type { Workflow } from './workflow'
import { useConfirmation } from './confirmation'

const ask = useConfirmation()

const props = defineProps<{ view: 'save'|'history'; workflow: Workflow; base?: api.Binding; dirty: boolean }>()
const emit = defineEmits<{
  close: []
  loaded: [snapshot: api.Snapshot]
  saved: [snapshot: api.Snapshot]
}>()

const modal = ref<HTMLDialogElement>()
const pending = ref(false)
const error = ref('')
const note = ref('')
const copy = ref(false)
const page = ref(0)
const next = ref(false)
const history = ref<(api.Revision & {name:string})[]>([])
const preview = ref<api.Snapshot>()
const time = (date: string) => new Date(date).toLocaleString('zh-CN', {hour12:false})
const title = computed(() => preview.value ? '查看 V' + preview.value.revision :
  {history:'版本历史', save:'保存版本'}[props.view])

async function perform(task: () => Promise<void>) {
  if (pending.value) return
  pending.value = true
  error.value = ''
  try { await task() }
  catch (e) { error.value = (e as Error).message }
  finally { pending.value = false }
}
async function fetchPage(index: number) {
  if (props.base) {
    const data = await api.versions(props.base.id, index)
    history.value = data.items
    next.value = data.hasNext
  }
  page.value = index
}
function load(index: number) {
  perform(() => fetchPage(index))
}
function save() {
  perform(async () => emit('saved',
    await api.saveWorkflow(props.workflow, note.value, copy.value ? undefined : props.base)))
}
function inspect(revision: number) {
  perform(async () => { preview.value = await api.openVersion(props.base!.id, revision) })
}
async function restore() {
  const base = props.base!
  const version = preview.value!.revision
  if (!await ask({
    title:'恢复 V'+version+'？', action:'确认恢复', danger:props.dirty,
    message:'将生成 V'+(base.revision+1)+' 并替换当前画布。未保存的修改会丢失，原有历史会保留。'
  })) return
  perform(async () => emit('loaded', await api.restoreVersion(base, version)))
}
onMounted(() => {
  modal.value?.showModal()
  if (props.view !== 'save') load(0)
})
</script>

<template>
  <dialog ref="modal" @cancel.prevent="!pending && emit('close')" :aria-label="title">
    <div class="heading">
      <History v-if="view==='history'"/><Save v-else/>
      <h2>{{title}}</h2>
      <button aria-label="关闭" :disabled="pending" @click="emit('close')"><X/></button>
    </div>
    <p class="problem" v-if="error" role="alert">{{error}}</p>
    <div v-if="view==='save'" class="body">
      <h3>{{workflow.name}}</h3>
      <p>{{workflow.nodes.length}} 个节点 · {{workflow.edges.length}} 条连线</p>
      <label class="note">版本说明（可选）
        <textarea v-model="note" maxlength="240" rows="3" placeholder="记录本次修改，例如调整停机判断条件"/>
      </label>
      <label class="copy" v-if="base"><input v-model="copy" type="checkbox"/>另存为新工作流</label>
      <div class="bottom">
        <p>{{!base || copy ? '将创建 V1' : dirty ? '将保存为 V'+(base.revision+1) : '内容未变化，不新增版本'}}</p>
        <button class="primary" :disabled="pending || (!!base && !dirty && !copy)" @click="save"><Save/>确认保存</button>
      </div>
    </div>
    <div v-else-if="preview && base" class="body">
      <h3>{{preview.workflow.name}}</h3>
      <p>{{time(preview.createdAt)}} · {{preview.note || '无版本说明'}}</p>
      <pre>{{JSON.stringify(preview.workflow, null, 2)}}</pre>
      <div class="bottom">
        <button :disabled="pending" @click="preview=undefined;error=''"><ArrowLeft/>返回历史</button>
        <button v-if="preview.revision < base.revision" class="primary" :disabled="pending" @click="restore">
          恢复为新版本
        </button>
      </div>
    </div>
    <div v-else class="body">
        <p>当前画布基于 V{{base?.revision}} · 恢复旧版本会新增一条记录</p>
        <article v-for="item in history" :key="item.revision">
          <FileClock/>
          <div>
            <b>V{{item.revision}}　{{item.name}}</b>
            <span v-if="item.restoredFrom">恢复自 V{{item.restoredFrom}}</span>
            <p>{{time(item.createdAt)}} · {{item.note || '无版本说明'}}</p>
          </div>
          <button class="outline" :disabled="pending" @click="inspect(item.revision)">查看 V{{item.revision}}</button>
        </article>
      <p v-if="pending">正在读取…</p>
      <div class="bottom" v-if="page || next">
        <button :disabled="pending || !page" @click="load(page-1)"><ArrowLeft/>上一页</button>
        <small>第 {{page+1}} 页</small>
        <button :disabled="pending || !next" @click="load(page+1)">下一页<ArrowRight/></button>
      </div>
    </div>
  </dialog>
</template>

<style scoped>
dialog { width:min(540px,94vw); max-height:85dvh; border:0; padding:0; color:inherit;
  border-radius:16px; box-shadow:0 20px 70px #13253933; overflow:auto }
dialog::backdrop { background:#11263e52; backdrop-filter:blur(2px) }
.heading,.bottom,article,.copy { display:flex; align-items:center; gap:10px }
.heading { position:sticky; top:0; background:white; border-bottom:1px solid var(--line); padding:14px 22px }
.heading>svg,article>svg { color:var(--teal); flex-shrink:0; width:21px }
.heading button { margin-left:auto }
.body { padding:18px 24px 22px; overflow-wrap:anywhere }
.problem { margin:16px 24px 0; padding:12px; background:#fff1ef; color:#a6342b; border-radius:8px }
article { padding:16px 0; border-bottom:1px solid var(--line) }
article>div { flex:1; min-width:0 }
article button { padding:7px 10px }
article span { background:var(--soft); color:var(--teal); font-weight:600 }
article span { display:inline-block; margin-left:8px; font-size:12px; padding:2px 6px; border-radius:5px }
p { margin:5px 0; font-size:13px }
h3 { font-size:16px }
.note { display:block; margin-top:20px; font-size:13px }
textarea { display:block; width:100%; margin:8px 0; padding:10px; resize:vertical; border:1px solid #ccd5df; border-radius:8px }
.copy { font-size:13px; gap:4px }
.copy input { accent-color:var(--teal) }
.bottom { margin-top:22px; justify-content:space-between }
pre { max-height:42vh; overflow:auto; white-space:pre-wrap; font:13px/1.6 monospace; padding:14px; background:#f3f6fa; border-radius:8px }
</style>
