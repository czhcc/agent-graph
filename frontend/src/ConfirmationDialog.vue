<script setup lang="ts">
import { onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { CircleHelp, TriangleAlert, X } from '@lucide/vue'
import type { Confirmation } from './confirmation'

const modal = ref<HTMLDialogElement>()
const current = shallowRef<Confirmation>()
let resolve: ((accepted: boolean) => void) | undefined

function ask(options: Confirmation): Promise<boolean> {
  if (resolve) return Promise.resolve(false)
  current.value = options
  return new Promise(done => { resolve = done })
}

function finish(accepted: boolean) {
  modal.value?.close()
  current.value = undefined
  resolve?.(accepted)
  resolve = undefined
}

watch(modal, el => el?.showModal(), {flush:'post'})
onBeforeUnmount(() => finish(false))
defineExpose({ ask })
</script>

<template>
  <dialog v-if="current" ref="modal" role="alertdialog" aria-labelledby="confirmation-title"
    aria-describedby="confirmation-message" :class="{destructive:current.danger}"
    @cancel.prevent="finish(false)" @keydown.stop>
    <div class="heading">
      <span><TriangleAlert v-if="current.danger"/><CircleHelp v-else/></span>
      <h2 id="confirmation-title">{{ current.title }}</h2>
      <button type="button" aria-label="关闭提示" @click="finish(false)"><X/></button>
    </div>
    <p id="confirmation-message">{{ current.message }}</p>
    <div class="choices">
      <button type="button" class="cancel" autofocus @click="finish(false)">取消</button>
      <button type="button" class="primary" @click="finish(true)">{{ current.action }}</button>
    </div>
  </dialog>
</template>

<style scoped>
dialog { width:min(420px,calc(100vw - 32px)); max-height:90dvh; padding:22px 24px; color:inherit;
  background:white; border:0; border-radius:16px; box-shadow:0 22px 80px #10283b35 }
dialog::backdrop { background:#15253859; backdrop-filter:blur(2px) }
.heading,.choices { display:flex; align-items:center; gap:10px }
.heading span { display:grid; place-items:center; width:34px; height:34px; border-radius:10px;
  color:var(--teal); background:var(--soft) }
.heading span svg { width:20px; height:20px }
.heading button { margin-left:auto; padding:8px; color:var(--muted) }
h2 { font-size:17px }
p { margin:16px 0 24px; color:#49596e; font-size:14px; line-height:1.75; white-space:pre-line; overflow-wrap:anywhere }
.choices { justify-content:flex-end }
.choices button { min-width:80px }
.cancel { border:1px solid #d5dde5; padding:8px 16px }
.destructive .heading span { background:#fff0ef; color:#b63840 }
.destructive .primary { background:#bd3741 }
.destructive .primary:hover:not(:disabled) { background:#a02a34 }
</style>
