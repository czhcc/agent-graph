<script setup lang="ts">
import { ref, watch, onMounted, type Component } from 'vue'
import { Search, X, SearchX } from '@lucide/vue'

const props=defineProps<{
  title:string; description:string; icon:Component; popup?:boolean
  editing:boolean; editTitle:string; busy:boolean; error:string; message:string
  count:number; total:number; placeholder:string; empty:string
}>()
const query=defineModel<string>('query',{required:true})
const emit=defineEmits<{close:[];cancel:[]}>()
const root=ref<HTMLElement>()
const form=ref<HTMLDialogElement>()
onMounted(()=>{
  if (root.value instanceof HTMLDialogElement) root.value.showModal()
})
watch(form, el=>el?.showModal(),{flush:'post'})
watch(()=>[props.error,props.message,props.editing],()=>{
  if (props.error || props.message) (form.value ?? root.value)?.scrollTo(0,0)
},{flush:'post'})
</script>

<template>
  <component :is="popup?'dialog':'section'" ref="root" :aria-label="title" class="collection"
    :class="{popup}" @cancel.self.prevent="!busy && emit('close')">
    <div class="page-content">
      <div class="page-title">
        <div><h1>{{title}}</h1><p>{{description}}</p></div>
        <div class="page-actions">
          <slot name="actions"/>
          <button v-if="popup" aria-label="关闭" :disabled="busy" @click="emit('close')"><X/></button>
        </div>
      </div>
      <div class="catalog-bar">
        <h2>全部<span>{{count}}{{query?' / '+total:''}}</span></h2>
        <label class="filter"><Search/><input v-model.trim="query" type="search" :aria-label="placeholder" :placeholder="placeholder"/></label>
      </div>
      <template v-if="!editing">
        <p v-if="error" class="feedback" role="alert">{{error}}</p>
        <p v-if="message" class="feedback ok" role="status">{{message}}</p>
      </template>
      <div v-if="!count" class="tile-empty">
        <component :is="query?SearchX:icon"/>
        <h3>{{busy?'正在读取…':query?'没有匹配的配置':empty}}</h3>
        <button v-if="query" @click="query=''">清除搜索</button>
        <p v-else-if="!busy"><slot name="hint"/></p>
      </div>
      <div v-else class="tiles"><slot/></div>
    </div>
    <dialog v-if="editing" ref="form" class="edit-resource" :aria-label="editTitle"
      @cancel.stop.prevent="!busy && emit('cancel')">
      <div class="edit-title">
        <component :is="icon"/><h2>{{editTitle}}</h2>
        <button type="button" aria-label="关闭编辑" :disabled="busy" @click="emit('cancel')"><X/></button>
      </div>
      <div class="edit-body">
        <p v-if="error" role="alert" class="feedback">{{error}}</p>
        <slot name="form"/>
      </div>
    </dialog>
  </component>
</template>

<style scoped>
.edit-resource,.popup { width:min(840px,94vw); max-height:90dvh; color:inherit; background:white;
  border:0; border-radius:18px; box-shadow:0 24px 90px #10283b30; padding:0; overflow:auto }
.edit-resource { width:min(var(--form-width,630px),94vw) }
dialog::backdrop { background:#172d4059; backdrop-filter:blur(3px) }
.popup .page-content { padding:24px }
.popup h1 { font-size:20px }
.edit-title { display:flex; align-items:center; gap:10px; background:white; padding:14px 22px; position:sticky;
  top:0; z-index:1; border-bottom:1px solid var(--line) }
.edit-title>svg { color:var(--accent); width:21px }
.edit-title button { margin-left:auto }
.edit-body { padding:22px; overflow-wrap:anywhere }
</style>
