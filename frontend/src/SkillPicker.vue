<script setup lang="ts">
import { computed, ref } from 'vue'
import { BookOpen, X } from '@lucide/vue'
import type { Skill } from './api'

const props = defineProps<{skills:Skill[]; selected:string[]; disabled:boolean}>()
const emit = defineEmits<{manage:[];change:[ids:string[]]}>()
const query = ref('')
const options = computed(()=>props.skills.filter(s=>s.enabled &&
  (s.name+' '+s.description).toLowerCase().includes(query.value.toLowerCase())))
const unavailable = computed(()=>props.selected.filter(id=>!props.skills.some(s=>s.id===id && s.enabled)))
function toggle(id:string) {
  emit('change',props.selected.includes(id) ? props.selected.filter(i=>i!==id) : [...props.selected,id])
}
</script>

<template>
  <div class="model-heading">
    <h3>Skill · {{selected.length}}</h3>
    <button type="button" @click="emit('manage')" :disabled="disabled"><BookOpen/>管理 Skill</button>
  </div>
  <button type="button" v-for="id in unavailable" :key="id" class="remove" @click="toggle(id)" :disabled="disabled">
    已失效 · {{skills.find(s=>s.id===id)?.name ?? id.slice(0,8)}} <X/>
  </button>
  <p v-if="!skills.some(s=>s.enabled)">暂无可用 Skill，请先导入或新建。</p>
  <template v-else>
    <p>智能体可按需加载已勾选的 Skill。</p>
    <input type="search" aria-label="搜索 Skill" placeholder="搜索名称或说明" v-model.trim="query"/>
    <div class="skill-list">
      <label v-for="s in options" :key="s.id" :class="{chosen:selected.includes(s.id)}">
        <input type="checkbox" :checked="selected.includes(s.id)" :aria-label="s.name"
          :disabled="disabled || (selected.length>=32 && !selected.includes(s.id))" @change="toggle(s.id)"/>
        <span>{{s.name}}<small :title="s.description">{{s.description}}</small></span>
      </label>
      <p v-if="!options.length">没有匹配的 Skill</p>
    </div>
  </template>
</template>

<style scoped>
.model-heading h3 { border:0; margin:0; padding:0 }
.skill-list { margin-top:8px; max-height:226px; overflow:auto; border:1px solid var(--line); border-radius:9px }
.skill-list label { display:flex; gap:9px; padding:10px; margin:0; cursor:pointer; overflow-wrap:anywhere }
.skill-list label+label { border-top:1px solid var(--line) }
.skill-list label:hover,.chosen { background:var(--soft) }
.skill-list input[type=checkbox] { flex:none; margin:2px 0; width:15px; height:15px; accent-color:var(--teal) }
.skill-list small { display:-webkit-box; -webkit-line-clamp:2; -webkit-box-orient:vertical; overflow:hidden; font-weight:400; margin-top:3px }
.skill-list p { padding:0 10px }
.remove { color:#ae3645; white-space:normal; overflow-wrap:anywhere; text-align:left }
</style>
