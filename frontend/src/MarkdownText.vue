<script lang="ts">
import MarkdownIt from 'markdown-it'

// Treat replies as untrusted text. Do not allow raw HTML or automatic remote image loads.
const md = new MarkdownIt({html:false, breaks:true, linkify:false})
md.renderer.rules.image = (tokens, i) => md.utils.escapeHtml(tokens[i].content || '图片')
md.validateLink = url => /^https?:\/\//i.test(url)
md.renderer.rules.link_open = (tokens, i, options, _env, renderer) => {
  tokens[i].attrSet('target','_blank')
  tokens[i].attrSet('rel','noopener noreferrer')
  return renderer.renderToken(tokens, i, options)
}
</script>

<script setup lang="ts">
import { computed } from 'vue'
const props = defineProps<{text:string}>()
const html = computed(() => md.render(props.text))
</script>

<template>
  <div class="markdown" v-html="html"/>
</template>

<style scoped>
.markdown { min-width:0; white-space:normal; overflow-wrap:anywhere; line-height:1.75; color:inherit }
.markdown :deep(p) { color:inherit; font-size:inherit; margin:0 0 .7em }
.markdown :deep(:is(h1,h2,h3,h4,h5,h6)) { display:block; font-size:1.06em; line-height:1.45; margin:1.1em 0 .5em; font-weight:650 }
.markdown :deep(h1) { font-size:1.35em }
.markdown :deep(h2) { font-size:1.2em }
.markdown :deep(strong) { font-size:inherit; letter-spacing:normal; font-weight:700 }
.markdown :deep(:is(ul,ol)) { padding-left:1.5em; margin:.45em 0 }
.markdown :deep(li) { margin:.22em 0 }
.markdown :deep(blockquote) { background:#f4f8fa; color:#475c71; border-left:3px solid #8dcac1; margin:.8em 0; padding:.6em .9em }
.markdown :deep(code) { font: .9em/1.6 ui-monospace,monospace; color:#295d61; background:#eaf3f3; border-radius:4px; padding:.12em .3em }
.markdown :deep(pre) { background:#172639; color:#e9f2fe; padding:15px; border-radius:10px; overflow:auto; white-space:pre; margin:.65em 0 }
.markdown :deep(pre code) { color:inherit; padding:0; background:none }
.markdown :deep(table) { display:block; max-width:100%; overflow-x:auto; border-collapse:collapse; margin:.85em 0; font-size:.94em }
.markdown :deep(:is(th,td)) { padding:.45em .85em; border:1px solid #dbe4ed; text-align:left }
.markdown :deep(th) { background:#eef6f6 }
.markdown :deep(a) { color:var(--teal); text-decoration:underline; text-underline-offset:3px }
.markdown :deep(hr) { border:none; border-top:1px solid var(--line) }
.markdown :deep(> :first-child) { margin-top:0 }
.markdown :deep(> :last-child) { margin-bottom:0 }
</style>
