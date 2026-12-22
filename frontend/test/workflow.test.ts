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

test('only model-enabled nodes can carry a model UUID, no profile credentials are exported', () => {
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

test('agent MCP tool grants round trip by server and name without service details', () => {
  const flow = JSON.parse(json)
  const refs = ['1','2'].map(n=>({serverId:'00000000-0000-0000-0000-00000000000'+n, name:'lookup'}))
  const agent = flow.nodes[2]
  agent.mcpTools = refs.map(t=>({...t,token:'dummy',endpoint:'http://localhost'}))
  const editor = readFlow(JSON.stringify(flow))
  assert.deepEqual(editor.nodes[2].data.mcpTools,refs)
  assert.deepEqual(writeFlow(editor.name,editor.nodes,editor.edges).nodes[2].mcpTools,refs)
  agent.mcpTools = [refs[0],refs[0]]
  assert.throws(()=>readFlow(JSON.stringify(flow)), /重复/)
  agent.mcpTools = [{serverId:'invalid',name:'lookup'}]
  assert.throws(()=>readFlow(JSON.stringify(flow)), /引用无效/)
  agent.mcpTools = []
  flow.nodes[0].mcpTools = refs
  assert.throws(()=>readFlow(JSON.stringify(flow)), /配置无效/)
})

test('Skill selection is limited to unique agent references, with no embedded files',()=>{
  const flow = JSON.parse(json)
  const ids = ['1','2'].map(n=>'00000000-0000-0000-0000-00000000000'+n)
  const agent = flow.nodes[2]
  Object.assign(agent,{skillIds:ids,markdown:'must-not-be-exported',resources:{'secret.md':'private'}})
  const editor=readFlow(JSON.stringify(flow))
  const result=writeFlow(editor.name,editor.nodes,editor.edges)
  assert.deepEqual(result.nodes[2].skillIds,ids)
  assert.ok(!JSON.stringify(result).includes('must-not-be-exported'))
  assert.ok(!JSON.stringify(result).includes('secret.md'))
  for (const invalid of [[ids[0],ids[0]],['invalid'],[null],ids[0]]) {
    agent.skillIds=invalid
    assert.throws(()=>readFlow(JSON.stringify(flow)),/Skill/)
  }
  delete agent.skillIds
  flow.nodes[0].skillIds=ids
  assert.throws(()=>readFlow(JSON.stringify(flow)),/Skill/)
})

test('shared agents replace inline settings during export and mixed imports are rejected',()=>{
  const editor=readFlow(json)
  const agentId='00000000-0000-0000-0000-000000000123'
  Object.assign(editor.nodes[2].data,{agentId,modelId:agentId,skillIds:[agentId],
    mcpTools:[{serverId:agentId,name:'private-tool'}],value:'private-prompt'})
  const out=writeFlow(editor.name,editor.nodes,editor.edges)
  const agent=out.nodes[2]
  assert.equal(agent.agentId,agentId)
  assert.equal(agent.value,'')
  assert.ok(!('modelId' in agent || 'skillIds' in agent || 'mcpTools' in agent))
  assert.equal(readFlow(JSON.stringify(out)).nodes[2].data.agentId,agentId)
  for (const change of [{agentId:'bad'},{value:'inline'},{modelId:agentId},{skillIds:[agentId]},
    {mcpTools:[{serverId:agentId,name:'lookup'}]},{type:'START'}]) {
    out.nodes[2]={...agent,...change}
    assert.throws(()=>readFlow(JSON.stringify(out)),/智能体引用无效/)
  }
})

import { externalAccess, kinds, upstream } from '../src/workflow.ts'

test('all node kinds and references survive export, upstream choices exclude parallel siblings',()=>{
  const demo=JSON.parse(readFileSync(new URL('../src/approval.json',import.meta.url),'utf8'))
  const editor=readFlow(JSON.stringify(demo))
  assert.deepEqual(writeFlow(editor.name,editor.nodes,editor.edges),demo)
  assert.equal(upstream(demo,'record').some(n=>n.id==='review'),false)
  assert.equal(upstream(demo,'merge').some(n=>n.id==='review'),true)
  assert.equal(kinds.length,24)
  const flow={version:1 as const,name:'nodes',edges:[],nodes:kinds.map((type,i)=>({
    id:'n'+i,type,label:type,value:'',x:0,y:i*100,config:{input:'{{n0.output}}'},
  }))}
  const imported=readFlow(JSON.stringify(flow))
  assert.deepEqual(writeFlow(imported.name,imported.nodes,imported.edges),flow)
  assert.ok(externalAccess(flow,'demo'))
  assert.throws(()=>readFlow(JSON.stringify({...flow,nodes:[{...flow.nodes[1],config:{apiKey:'private'}}]})),/配置/)
})

test('scoped variables and assignments round trip without runtime values or environment credentials',()=>{
  const raw=JSON.parse(readFileSync(new URL('../src/variables.json',import.meta.url),'utf8'))
  const before=structuredClone(raw)
  raw.variables[0].currentValue='sensitive'
  raw.nodes[2].assignments[0].secret='sensitive'
  raw.environment={key:'sensitive'}
  const data=readFlow(JSON.stringify(raw))
  assert.deepEqual(writeFlow(data.name,data.nodes,data.edges,data.variables),before)
  raw.variables.push(raw.variables[0])
  assert.throws(()=>readFlow(JSON.stringify(raw)),/重复/)
  raw.variables.pop()
  raw.nodes[2].assignments[0].operation='INVALID'
  assert.throws(()=>readFlow(JSON.stringify(raw)),/赋值/)
})
