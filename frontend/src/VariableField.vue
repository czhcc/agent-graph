<script setup lang="ts">
import { computed, nextTick, ref } from 'vue'
import { Braces } from '@lucide/vue'
import { branching, type Workflow } from './workflow'

const props = defineProps<{title:string; sources:Workflow['nodes']; rows?:number; locals?:boolean; placeholder?:string}>()
const model = defineModel<string>({default:''})
const editor = ref<HTMLTextAreaElement|HTMLInputElement>()
const optional = ref(false)
const visible = ref(false)
const choices = computed(()=>{
  return props.sources.map(n=>{
    const fields = [n.id+'.output', n.id+'.input']
    if (branching.includes(n.type) && n.type!=='PARALLEL') fields.push(n.id+'.branch')
    if (n.type==='ASSIGN' && n.value) fields.push('vars.'+n.value)
    if (n.type==='EXTRACT') fields.push(...n.value.split(/[,，\n]/).map(s=>n.id+'.output.'+s.trim()))
    return {name:n.label+' · '+n.id,fields}
  })
})
function insert(event:Event) {
  const select=event.target as HTMLSelectElement
  const key=select.value
  if (!key) return
  const token='{{'+key+(optional.value && key.includes('.')?'?':'')+'}}'
  const el=editor.value!
  const start=el.selectionStart ?? model.value.length
  model.value=model.value.slice(0,start)+token+model.value.slice(el.selectionEnd ?? start)
  select.value=''
  visible.value=false
  nextTick(()=>{el.focus();el.setSelectionRange(start+token.length,start+token.length)})
}
</script>

<template>
  <div class="var-field">
    <div class="var-heading"><b>{{title}}</b>
      <button type="button" :aria-expanded="visible" :aria-label="title+'插入变量'" @click="visible=!visible"><Braces/>变量</button>
    </div>
    <div v-if="visible" class="var-menu">
      <select :aria-label="title+'上游变量'" @change="insert">
        <option value="">选择变量插入光标处</option>
        <option value="input">当前输入 · input</option>
        <template v-if="locals">
          <option value="item">当前项 · item</option><option value="index">序号 · index</option>
          <option value="previous">上次结果 · previous</option>
        </template>
        <optgroup v-for="choice in choices" :key="choice.name" :label="choice.name">
          <option v-for="field in choice.fields" :key="field" :value="field">{{field}}</option>
        </optgroup>
      </select>
      <label><input type="checkbox" v-model="optional"/>允许分支未执行或字段为空</label>
      <p v-pre>可追加 JSON 路径，如 {{api.output.items.0.name}}</p>
    </div>
    <textarea v-if="rows" ref="editor" :rows="rows" :aria-label="title" :placeholder="placeholder" v-model="model" maxlength="4000"/>
    <input v-else ref="editor" :aria-label="title" :placeholder="placeholder" v-model="model" maxlength="4000"/>
  </div>
</template>

<style scoped>
.var-field { margin-top:16px }
.var-heading,.var-menu label { display:flex; align-items:center; justify-content:space-between; font-size:13px }
.var-heading button { font-size:12px; padding:4px 6px; gap:4px; color:var(--teal); background:var(--soft) }
.var-menu { padding:8px; background:#f3f7fa; border-radius:8px; margin-top:6px }
.var-menu label { justify-content:flex-start; gap:6px; font-weight:400; margin:8px 0; font-size:12px }
.var-menu input { width:auto; margin:0; accent-color:var(--teal) }
.var-menu p { margin:0 }
</style>
