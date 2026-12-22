<script setup lang="ts">
import { Cpu, Plug, BookOpen } from '@lucide/vue'
import type { CallEvent } from './workflow'
defineProps<{events:CallEvent[]}>()
const types = {
  MODEL:{icon:Cpu,title:'大模型'},
  MCP:{icon:Plug,title:'MCP'},
  SKILL:{icon:BookOpen,title:'Skill'},
}
function state(event:CallEvent) {
  if(event.status==='RUNNING') return event.kind==='SKILL'?'加载中':'调用中'
  if(event.status==='FAILED') return '失败'
  return event.kind==='SKILL'?'已加载':'成功'
}
</script>

<template>
  <ol class="timeline" aria-label="执行过程">
    <li v-for="(item,i) in events" :key="i" :class="[item.kind,item.status]">
      <span class="marker"><component :is="types[item.kind].icon"/></span>
      <div class="event-body">
        <div class="event-name">{{types[item.kind].title}} · {{item.name}} · <b>{{state(item)}}</b></div>
        <small v-if="item.status!=='RUNNING'">{{item.elapsedMs}} ms
          <template v-if="item.inputTokens!=null"> · 输入 {{item.inputTokens}} / 输出 {{item.outputTokens}} tokens</template>
        </small>
        <template v-if="item.kind==='MCP'">
          <h4>调用参数</h4><pre>{{item.arguments}}</pre>
          <template v-if="item.result!=null"><h4>返回结果</h4><pre>{{item.result||'（空）'}}</pre></template>
        </template>
      </div>
    </li>
  </ol>
</template>

<style scoped>
.timeline { list-style:none; margin:16px 0 6px; padding:0; font-size:12px }
li { display:flex; gap:9px; position:relative; padding-bottom:14px; --tone:#4d6bbb; --pale:#ecf2ff }
li:not(:last-child)::before { content:''; position:absolute; top:24px; bottom:0; left:11px; border-left:1px solid var(--line) }
li.MCP { --tone:#127f74; --pale:#e4f6f2 }
li.SKILL { --tone:#976020; --pale:#fff1df }
.marker { display:grid; place-items:center; flex:none; width:24px; height:24px; background:var(--pale); color:var(--tone); border-radius:7px }
.marker svg { width:15px; height:15px }
.event-body { min-width:0; flex:1; padding-top:2px }
.event-name { font-weight:550; line-height:1.65; overflow-wrap:anywhere }
b { font-weight:500; color:var(--teal) }
.FAILED b { color:#b7394b }
.RUNNING b { color:#905b15 }
.RUNNING .marker { outline:2px solid #b5ddd7 }
small { font-size:11px }
h4 { margin:8px 0 4px; font-size:12px; color:#51657d }
pre { margin:0; max-height:170px; overflow:auto; white-space:pre-wrap; overflow-wrap:anywhere; padding:8px; border-radius:7px;
  font:12px/1.6 ui-monospace,monospace; background:#f3f6fa }
</style>
