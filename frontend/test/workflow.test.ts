import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { readFlow, writeFlow } from '../src/workflow.ts'

const json = readFileSync(new URL('../src/example.json', import.meta.url), 'utf8')
test('round trip keeps named output handles and strips UI state', () => {
  const editor = readFlow(json)
  editor.nodes[0].selected = true
  assert.deepEqual(writeFlow(editor.name, editor.nodes, editor.edges), JSON.parse(json))
})
test('invalid imports do not create dangling edges or duplicate nodes', () => {
  const data = JSON.parse(json)
  data.nodes[0].id = 'other'
  assert.throws(() => readFlow(JSON.stringify(data)), /连线/)
  data.nodes[0].id = 'end'
  assert.throws(() => readFlow(JSON.stringify(data)), /重复/)
  assert.throws(() => readFlow('{"version":2}'))
})

import { migrateAdmin } from '../src/admin.ts'
test('Admin graph migrates its layout and system prompt without provider settings', () => {
  const nodes = ['Start', 'LLM', 'End'].map((type, i) => ({
    type, id: String(i), name: type, position: {x: 20, y: 100*i},
    config: {node_param: {sys_prompt_content:'助手', model_config:{name:'external'}}},
  }))
  const edges = [{source:'0',target:'1'}, {source:'1',target:'2'}]
  const workflow = migrateAdmin(JSON.stringify({name:'迁移', config:JSON.stringify({nodes,edges})}))
  assert.deepEqual(workflow.nodes.map(n=>n.type), ['START','AGENT','END'])
  assert.equal(workflow.nodes[1].value, '助手')
  assert.equal(workflow.edges[0].target, workflow.nodes[1].id)
  assert.ok(!JSON.stringify(workflow).includes('external'))
  assert.equal(readFlow(JSON.stringify(workflow)).nodes.length, 3)
  nodes[1].type = 'Script'
  assert.throws(() => migrateAdmin(JSON.stringify({nodes,edges})), /Script/)
})

test('only agent nodes can carry a model UUID, no profile credentials are exported', () => {
  const data = JSON.parse(json)
  const id = '00000000-0000-0000-0000-000000000123'
  Object.assign(data.nodes[2], {modelId:id,apiKey:'not-a-secret',baseUrl:'http://localhost'})
  const editor = readFlow(JSON.stringify(data))
  const out = writeFlow(editor.name, editor.nodes, editor.edges)
  assert.equal(out.nodes[2].modelId,id)
  assert.ok(!JSON.stringify(out).includes('not-a-secret'))
  assert.ok(!JSON.stringify(out).includes('baseUrl'))
  data.nodes[0].modelId = id
  assert.throws(() => readFlow(JSON.stringify(data)), /模型引用/)
  delete data.nodes[0].modelId
  data.nodes[2].modelId = 'unknown'
  assert.throws(() => readFlow(JSON.stringify(data)), /模型引用/)
})
