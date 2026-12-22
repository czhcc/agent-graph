import type { Node, Edge } from '@xyflow/vue'

export const kinds = ['START','END','AGENT','LLM','CLASSIFY','EXTRACT','KNOWLEDGE','DOCUMENT',
  'CONDITION','LOOP','ITERATE','PARALLEL','JOIN','ASSIGN','AGGREGATE','TEMPLATE','LIST',
  'MCP','HTTP','CODE','INPUT','OUTPUT','APPROVAL','SUBFLOW'] as const
export const modelNodes = ['AGENT','LLM','CLASSIFY','EXTRACT']
export const branching = ['CONDITION','CLASSIFY','APPROVAL','PARALLEL']
const options = ['input','operator','limit','until','separator','mode','url','method','workflowId','revision','bearer']
export const variableTypes=['String','Number','Boolean','Object','Array'] as const
export type VariableType=typeof variableTypes[number]
export type Definition={name:string;scope:'vars'|'conversation';description:string;type:VariableType;defaultValue:string}
export const operations={SET:'设置值',ADD:'数值累加',APPEND:'追加',CLEAR:'清空',RESET:'恢复默认值'}
export type Assignment={target:string;operation:keyof typeof operations;value:string}
export type Change={key:string;type:VariableType;operation:'INIT'|keyof typeof operations;before:string|null;after:string|null}

function readDefinitions(items:Definition[]=[]):Definition[] {
  if(!Array.isArray(items)||items.length>64) throw new Error('变量定义无效或超过 64 个')
  const keys=new Set<string>()
  return items.map(({scope,name,type,defaultValue,description})=>{
    const key=scope+'.'+name
    if (!['vars','conversation'].includes(scope)||typeof name!=='string'||!/^[a-zA-Z][a-zA-Z0-9_-]{0,47}$/.test(name)
      ||keys.has(key)||!variableTypes.includes(type)||typeof defaultValue!=='string'||defaultValue.length>16000
      ||(description!=null&&typeof description!=='string')) throw new Error('变量定义无效或重复')
    keys.add(key)
    return {scope,name,type,defaultValue,description:description??''}
  })
}
function readAssignments(items:Assignment[]=[],type:Kind) {
  if (!Array.isArray(items)||items.length>16||(items.length&&type!=='ASSIGN')) throw new Error('赋值配置无效')
  if(!items.length) return {}
  return {assignments:items.map(({target,operation,value})=>{
    if(typeof target!=='string'||!Object.hasOwn(operations,operation)||typeof value!=='string'||value.length>4000)
      throw new Error('赋值操作无效')
    return {target,operation,value}
  })}
}
export type Options = Record<string,string>
function settings(data?:Options) {
  if (data==null) return {}
  if (typeof data!=='object'||Array.isArray(data)||Object.entries(data).some(([key,value])=>
    !options.includes(key)||typeof value!=='string'||value.length>4000)) throw new Error('节点配置无效')
  return Object.keys(data).length ? {config:{...data}} : {}
}
export type Kind = typeof kinds[number]
export type ToolRef = {serverId:string; name:string}
export type CallEvent = {
  kind:'MODEL'|'MCP'|'SKILL'; name:string; status:'RUNNING'|'FAILED'|'SUCCEEDED'; elapsedMs:number
  arguments?:string|null; result?:string|null; inputTokens?:number|null; outputTokens?:number|null
}
export type ToolCall = {server:string; tool:string; status:string; elapsedMs:number}
export type Data = { kind: Kind; assignments?:Assignment[]; config?: Options; label: string; value: string; agentId?:string; modelId?: string; mcpTools?:ToolRef[]; skillIds?:string[] }
export type Card = Node<Data, 'card'>
export type Link = { source: string; target: string; branch?: string | null }
export type Workflow = {
  version: 1
  name: string
  variables?:Definition[]
  nodes: { id: string; type: Kind; assignments?:Assignment[]; config?: Options; label: string; value: string; agentId?: string|null; modelId?: string | null; mcpTools?:ToolRef[]; skillIds?:string[]; x: number; y: number }[]
  edges: Link[]
}
export type Result = {
  runId: string
  elapsedMs: number
  mode: string
  output: string
  steps: { changes?:Change[]|null; id: string; label: string; type: Kind; input:string; agent?:string|null; model?:string|null; events?:CallEvent[]|null; toolCalls?:ToolCall[]|null; skillLoads?:{name:string;version:number;path:string;status:string}[]|null; status:"RUNNING"|"SUCCEEDED"|"FAILED"|"WAITING"; output: string; branch: string; elapsedMs: number }[]
}

export function connection({ source, target, branch }: Link): Edge {
  return {
    id: source + ':' + (branch || 'out') + ':' + target,
    source, target, sourceHandle: branch || null,
    type: 'default',
    selectable: true,
  }
}

const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
function readSkills(type:Kind, ids?:string[]):string[] {
  if (ids==null) return []
  if (!Array.isArray(ids) || ids.length>32 || (ids.length && type!=='AGENT') ||
      ids.some(id=>typeof id!=='string' || !uuid.test(id))) throw new Error('Skill 引用无效')
  const normalized = ids.map(id=>id.toLowerCase())
  if (new Set(normalized).size!==normalized.length) throw new Error('Skill 引用重复')
  return normalized
}

function readTools(type:Kind, refs?:ToolRef[]):ToolRef[] {
  if (refs == null) return []
  if (!Array.isArray(refs) || refs.length>128 || (refs.length && type!=='AGENT' && type!=='MCP') || (type==='MCP' && refs.length>1)) throw new Error('MCP 工具配置无效')
  const keys = new Set<string>()
  return refs.map(ref => {
    if (!ref || typeof ref.serverId!=='string' || !uuid.test(ref.serverId) ||
        typeof ref.name!=='string' || !ref.name.trim() || ref.name.length>256) throw new Error('MCP 工具引用无效')
    const serverId = ref.serverId.toLowerCase()
    const key = serverId+'/'+ref.name
    if (keys.has(key)) throw new Error('MCP 工具重复')
    keys.add(key)
    return {serverId,name:ref.name}
  })
}

export function readFlow(raw: string) {
  const data: Workflow = JSON.parse(raw)
  if (data?.version !== 1 || typeof data.name !== 'string' || !Array.isArray(data.nodes)
    || !Array.isArray(data.edges) || data.nodes.length > 32 || data.edges.length > 64) {
    throw new Error('需要 Agent Graph v1 格式的 JSON 文件')
  }
  const ids = new Set<string>()
  const nodes = data.nodes.map(({ id, type, label, value, x, y, agentId, modelId, mcpTools, skillIds, config, assignments }): Card => {
    if (typeof id !== 'string' || !/^[a-zA-Z][a-zA-Z0-9_-]{0,47}$/.test(id) || ids.has(id)
      || !kinds.includes(type) || typeof label !== 'string' || (typeof value !== 'string' && !((type==='START' || type==='END' || agentId!=null) && value == null))
      || !Number.isFinite(x) || !Number.isFinite(y) || Math.abs(x)>100000 || Math.abs(y)>100000) {
      throw new Error('节点数据无效或 ID 重复')
    }
    if (modelId != null && (!modelNodes.includes(type) || typeof modelId !== 'string'
      || !uuid.test(modelId))) {
      throw new Error('智能体模型引用无效')
    }
    if (agentId!=null && (type!=='AGENT' || typeof agentId!=='string' || !uuid.test(agentId) ||
      value || modelId!=null || mcpTools?.length || skillIds?.length)) {
      throw new Error('智能体引用无效，不能同时指定节点独立配置')
    }
    ids.add(id)
    return { id, type: 'card', position: { x, y }, data: { kind: type, label, ...settings(config), ...readAssignments(assignments,type), value: value ?? '', agentId:agentId?.toLowerCase(), modelId: modelId?.toLowerCase(), mcpTools:readTools(type,mcpTools), skillIds:readSkills(type,skillIds) } }
  })
  const edges = data.edges.map(edge => {
    if (!ids.has(edge.source) || !ids.has(edge.target) || ![undefined, null, '', 'yes', 'no'].includes(edge.branch)) {
      throw new Error('连线数据无效')
    }
    return connection(edge)
  })
  return { name: data.name, nodes, edges, variables:readDefinitions(data.variables) }
}

export function writeFlow(name: string, nodes: Card[], edges: Edge[],variables:Definition[]=[]): Workflow {
  return {
    version: 1, name, ...(variables.length?{variables:readDefinitions(variables)}:{}),
    nodes: nodes.map(({ id, data, position }) => ({
      id, type: data.kind, label: data.label, value:data.agentId ? '' : data.value, x: position.x, y: position.y, ...settings(data.config),
      ...readAssignments(data.assignments,data.kind),
      ...(data.agentId ? {agentId:data.agentId} : {
        ...(data.skillIds?.length ? {skillIds:[...data.skillIds]} : {}),
        ...(data.mcpTools?.length ? {mcpTools:data.mcpTools.map(({serverId,name})=>({serverId,name}))} : {}),
        ...(data.modelId ? {modelId:data.modelId} : {}),
      }),
    })),
    edges: edges.map(({ source, target, sourceHandle }) =>
      sourceHandle ? { source, target, branch: sourceHandle } : { source, target }),
  }
}


type AgentAccess = {id:string; modelId?:string|null}

export function usesModel(flow: Workflow, defaultMode: string, agents:AgentAccess[] = []) {
  return flow.nodes.some(n => modelNodes.includes(n.type) && (n.modelId || defaultMode === 'openai' || (n.agentId && agents.find(a=>a.id===n.agentId)?.modelId)))
}

export function externalAccess(flow:Workflow, mode:string, agents:AgentAccess[]) {
  return usesModel(flow,mode,agents) || flow.nodes.some(n=>['HTTP','MCP','SUBFLOW'].includes(n.type) || n.config?.workflowId)
}

// Follow actual edges, independent of node positions or creation order.
export function upstream(flow:Workflow,id:string) {
  const seen = new Set([id])
  const visit = (target:string) => {
    for (const e of flow.edges) if (e.target===target && !seen.has(e.source)) {
      seen.add(e.source)
      visit(e.source)
    }
  }
  visit(id)
  return flow.nodes.filter(n=>n.id!==id && seen.has(n.id))
}
