<script setup lang="ts">
import {computed} from 'vue'
import {operations,type Result,type Change} from './workflow'
const props=defineProps<{steps:Result['steps']}>()
const labels={...operations,INIT:'初始化'}
const show=(value:string|null)=>value==null?'未设置':value===''?'空字符串':value
const entries=computed(()=>props.steps.flatMap(step=>{
  const prefix=step.id.slice(0,step.id.lastIndexOf('/')+1)
  return (step.changes??[]).map(change=>({...change,label:step.label,key:prefix+change.key}))
}))
const current=computed(()=>{
  const map=new Map<string,Change>()
  for(const e of entries.value)map.set(e.key,e)
  return [...map.values()]
})
const history=computed(()=>entries.value.filter(e=>e.operation!=='INIT'))
</script>

<template>
  <section class="variables" aria-label="变量详情">
    <h4>当前值 · {{current.length}}</h4>
    <p v-if="!current.length">本轮暂无自定义变量记录。</p>
    <div v-for="v in current" :key="v.key" class="row">
      <b>{{v.key}}</b> <small>{{v.type}}</small>
      <pre>{{show(v.after)}}</pre>
    </div>
    <h4>变更记录 · {{history.length}}</h4>
    <div v-for="(item,i) in history" :key="i" class="row">
      <b>{{item.label}} · {{labels[item.operation]}}</b>
      <code>{{item.key}}</code>
      <div class="diff"><span>修改前</span><pre>{{show(item.before)}}</pre>
        <span>修改后</span><pre>{{show(item.after)}}</pre></div>
    </div>
  </section>
</template>
<style scoped>
.variables { font-size:12px; overflow-wrap:anywhere }
h4 { font-size:13px; margin:18px 0 10px }
.row { border:1px solid var(--line); border-radius:9px; padding:10px; margin:8px 0 }
.row small { display:inline; color:var(--teal); font-size:11px }
code { display:block; margin:4px 0; width:fit-content; max-width:100% }
pre { background:#f4f7fa; font:12px/1.55 ui-monospace,monospace; white-space:pre-wrap; overflow:auto; max-height:130px; margin:6px 0 0; padding:7px; border-radius:6px }
.diff { display:grid; grid-template-columns:auto minmax(0,1fr); gap:6px; align-items:center; color:var(--muted) }
.diff pre { margin:0; color:#223247 }
.diff pre:last-child { background:var(--soft); color:var(--teal) }
</style>
