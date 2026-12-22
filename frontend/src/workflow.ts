import type { Node, Edge } from '@xyflow/vue'

export const kinds = ['START','END','AGENT','LLM','CLASSIFY','EXTRACT','KNOWLEDGE','DOCUMENT',
  'CONDITION','LOOP','ITERATE','PARALLEL','JOIN','ASSIGN','AGGREGATE','TEMPLATE','LIST',
  'MCP','HTTP','CODE','INPUT','OUTPUT','APPROVAL','SUBFLOW'] as const
export const modelNodes = ['AGENT','LLM','CLASSIFY','EXTRACT']
export const branching = ['CONDITION','CLASSIFY','APPROVAL','PARALLEL']
const options = ['input','operator','limit','until','separator','mode','url','method','workflowId','revision']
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
export type Data = { kind: Kind; config?: Options; label: string; value: string; agentId?:string; modelId?: string; mcpTools?:ToolRef[]; skillIds?:string[] }
export type Card = Node<Data, 'card'>
export type Link = { source: string; target: string; branch?: string | null }
export type Workflow = {
  version: 1
  name: string
  nodes: { id: string; type: Kind; config?: Options; label: string; value: string; agentId?: string|null; modelId?: string | null; mcpTools?:ToolRef[]; skillIds?:string[]; x: number; y: number }[]
  edges: Link[]
}
export type Result = {
  runId: string
  elapsedMs: number
  mode: string
  output: string
  steps: { id: string; label: string; type: Kind; input:string; agent?:string|null; model?:string|null; events?:CallEvent[]|null; toolCalls?:ToolCall[]|null; skillLoads?:{name:string;version:number;path:string;status:string}[]|null; status:"RUNNING"|"SUCCEEDED"|"FAILED"|"WAITING"; output: string; branch: string; elapsedMs: number }[]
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
  const nodes = data.nodes.map(({ id, type, label, value, x, y, agentId, modelId, mcpTools, skillIds, config }): Card => {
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
    return { id, type: 'card', position: { x, y }, data: { kind: type, label, ...settings(config), value: value ?? '', agentId:agentId?.toLowerCase(), modelId: modelId?.toLowerCase(), mcpTools:readTools(type,mcpTools), skillIds:readSkills(type,skillIds) } }
  })
  const edges = data.edges.map(edge => {
    if (!ids.has(edge.source) || !ids.has(edge.target) || ![undefined, null, '', 'yes', 'no'].includes(edge.branch)) {
      throw new Error('连线数据无效')
    }
    return connection(edge)
  })
  return { name: data.name, nodes, edges }
}

export function writeFlow(name: string, nodes: Card[], edges: Edge[]): Workflow {
  return {
    version: 1, name,
    nodes: nodes.map(({ id, data, position }) => ({
      id, type: data.kind, label: data.label, value:data.agentId ? '' : data.value, x: position.x, y: position.y, ...settings(data.config),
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


type AgentAccess = {id:string; name:string; modelId?:string|null; mcpTools:ToolRef[]; skillIds:string[]}

export function usesModel(flow: Workflow, defaultMode: string, agents:AgentAccess[] = []) {
  return flow.nodes.some(n => modelNodes.includes(n.type) && (n.modelId || defaultMode === 'openai' || (n.agentId && agents.find(a=>a.id===n.agentId)?.modelId)))
}

export function externalAccess(flow:Workflow, mode:string, agents:AgentAccess[]) {
  return usesModel(flow,mode,agents) || flow.nodes.some(n=>['HTTP','MCP','SUBFLOW'].includes(n.type) || n.config?.workflowId)
}

export function accessNotice(flow:Workflow, servers:{id:string; name:string}[], skills:{id:string;name:string}[], agents:AgentAccess[] = []) {
  const nodes = flow.nodes.map(n=>{
    if (!n.agentId) return n
    const agent = agents.find(a=>a.id===n.agentId)
    if (!agent) throw new Error('智能体缺失，请重新选择')
    return {label:n.label+'（'+agent.name+'）',skillIds:agent.skillIds,mcpTools:agent.mcpTools}
  })
  const direct = flow.nodes.filter(n=>n.type==='HTTP').map(n=>n.config?.url).join('、')
  const nested = flow.nodes.some(n=>n.config?.workflowId) ? '子工作流可能调用模型或外部服务。' : ''
  return nested + (direct ? '将请求 '+direct+'。' : '') + grantNotice(nodes,servers,skills)
}

export function grantNotice(nodes:{label:string; mcpTools?:ToolRef[]; skillIds?:string[]}[],
                            servers:{id:string; name:string}[], skills:{id:string;name:string}[]) {
  const labels = new Map(servers.map(s => [s.id, s.name]))
  const names = nodes.flatMap(n => n.mcpTools?.map(t =>
    n.label+' → '+(labels.get(t.serverId) ?? t.serverId)+' / '+t.name) ?? [])
  const skillNames = new Map(skills.map(s=>[s.id,s.name]))
  const available = nodes.flatMap(n=>n.skillIds?.map(id=>n.label+' → '+(skillNames.get(id) ?? id)) ?? [])
  const notice = available.length ? '模型可读取 Skill 正文及参考文件（'+available.join('、')+'）。' : ''
  return notice + (names.length ? '已授权 MCP 工具（'+[...new Set(names)].join('、')+'），可能直接或由模型向服务发送参数并执行操作。' : '')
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
