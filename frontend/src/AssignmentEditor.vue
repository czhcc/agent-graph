<script setup lang="ts">
import { Plus, Trash2, ArrowUp } from '@lucide/vue'
import {operations, type Assignment,type Workflow} from './workflow'
import {useVariables} from './variableContext'
import VariableField from './VariableField.vue'

const props=defineProps<{rules:Assignment[];sources:Workflow['nodes']}>()
const emit=defineEmits<{assign:[rules:Assignment[]]}>()
const value=defineModel<string>({required:true})
const {definitions,manage}=useVariables()
const definition=(key:string)=>definitions.value.find(v=>v.scope+'.'+v.name===key)
function add(){
  const item=definitions.value.find(v=>!props.rules.some(r=>r.target===v.scope+'.'+v.name))??definitions.value[0]
  if(!item) return manage()
  emit('assign',[...props.rules,{target:item.scope+'.'+item.name,operation:'SET',value:'{{input}}'}])
}
function update(index:number,change:Partial<Assignment>){
  emit('assign',props.rules.map((r,i)=>i===index?{...r,...change}:r))
}
function operation(index:number,event:Event){
  const op=(event.target as HTMLSelectElement).value as Assignment['operation']
  update(index,{operation:op,value:['RESET','CLEAR'].includes(op)?'':op==='ADD'?'1':props.rules[index].value||'{{input}}'})
}
function up(i:number){
  const copy=[...props.rules]
  copy.splice(i-1,0,...copy.splice(i,1))
  emit('assign',copy)
}
</script>

<template>
  <div class="rule-top"><b>变量赋值</b><button type="button" @click="manage">管理变量</button></div>
  <template v-if="!rules.length">
    <label>临时变量名<input v-model="value" maxlength="48" placeholder="result"/></label>
    <p>默认把输入保存为 <code v-text="'{{vars.'+value+'}}'"/>。切换为指定变量赋值后会替换此临时绑定。</p>
  </template>
  <div v-for="(r,i) in rules" :key="i" class="rule">
    <div class="rule-top">
      <b>操作 {{i+1}}</b>
      <button v-if="i" type="button" aria-label="上移操作" @click="up(i)"><ArrowUp/></button>
      <button type="button" aria-label="移除操作" :title="rules.length===1?'移除并返回临时变量模式':'移除操作'" @click="emit('assign',rules.filter((_,j)=>j!==i))"><Trash2/></button>
    </div>
    <select aria-label="赋值目标" :value="r.target" @change="update(i,{target:($event.target as HTMLSelectElement).value,operation:'SET',value:'{{input}}'})">
      <option v-if="!definition(r.target)" :value="r.target" disabled>{{r.target}} · 已失效</option>
      <option v-for="d in definitions" :key="d.scope+'.'+d.name" :value="d.scope+'.'+d.name">{{d.scope}}.{{d.name}} · {{d.type}}</option>
    </select>
    <select aria-label="赋值操作" :value="r.operation" @change="operation(i,$event)">
      <option v-for="(label,op) in operations" :key="op" :value="op"
        :disabled="(op==='ADD'&&definition(r.target)?.type!=='Number')||(op==='APPEND'&&!['Array','String'].includes(definition(r.target)?.type??''))">{{label}}</option>
    </select>
    <VariableField v-if="!['CLEAR','RESET'].includes(r.operation)" title="赋值内容" :model-value="r.value"
      @update:model-value="update(i,{value:$event})" :sources="sources" :rows="2"/>
    <p v-if="definition(r.target)?.type==='Array'&&r.operation==='APPEND'">一次追加一项。可填写 JSON 或普通文本。</p>
  </div>
  <button type="button" class="add" :disabled="rules.length>=16" @click="add"><Plus/>{{rules.length?'添加操作':definitions.length?'指定变量赋值':'先定义变量'}}</button>
  <p v-if="rules.length">按顺序执行，后续操作可使用前面的新值。节点仍输出输入原文。</p>
</template>

<style scoped>
.rule-top { display:flex; align-items:center; margin-top:14px; font-size:13px }
.rule-top b { margin-right:auto }
.rule-top button,.add { color:var(--teal); font-size:12px; padding:5px 7px }
.rule { margin:10px 0; background:#f5f8fb; border-radius:10px; padding:10px; border:1px solid var(--line) }
.rule .rule-top { margin:0 }
.rule :deep(.var-field) { margin-top:8px }
.add { width:100%; background:var(--soft); margin-top:12px; padding:9px }
</style>
