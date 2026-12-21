import type { Node, Edge } from '@xyflow/vue'

export const kinds = ['START', 'AGENT', 'CONDITION', 'TEMPLATE', 'END'] as const
export type Kind = typeof kinds[number]
export type Data = { kind: Kind; label: string; value: string; modelId?: string }
export type Card = Node<Data, 'card'>
export type Link = { source: string; target: string; branch?: string | null }
export type Workflow = {
  version: 1
  name: string
  nodes: { id: string; type: Kind; label: string; value: string; modelId?: string | null; x: number; y: number }[]
  edges: Link[]
}
export type Result = {
  runId: string
  elapsedMs: number
  mode: string
  output: string
  steps: { id: string; label: string; type: Kind; input:string; model?:string|null; status:"RUNNING"|"SUCCEEDED"|"FAILED"; output: string; branch: string; elapsedMs: number }[]
}

export function connection({ source, target, branch }: Link): Edge {
  return {
    id: source + ':' + (branch || 'out') + ':' + target,
    source, target, sourceHandle: branch || null,
    type: 'default',
    selectable: true,
  }
}

export function readFlow(raw: string) {
  const data: Workflow = JSON.parse(raw)
  if (data?.version !== 1 || typeof data.name !== 'string' || !Array.isArray(data.nodes)
    || !Array.isArray(data.edges) || data.nodes.length > 32 || data.edges.length > 64) {
    throw new Error('需要 Agent Graph v1 格式的 JSON 文件')
  }
  const ids = new Set<string>()
  const nodes = data.nodes.map(({ id, type, label, value, x, y, modelId }): Card => {
    if (typeof id !== 'string' || !/^[a-zA-Z][a-zA-Z0-9_-]{0,47}$/.test(id) || ids.has(id)
      || !kinds.includes(type) || typeof label !== 'string' || (typeof value !== 'string' && !((type==='START' || type==='END') && value == null))
      || !Number.isFinite(x) || !Number.isFinite(y) || Math.abs(x)>100000 || Math.abs(y)>100000) {
      throw new Error('节点数据无效或 ID 重复')
    }
    if (modelId != null && (type !== 'AGENT' || typeof modelId !== 'string'
      || !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(modelId))) {
      throw new Error('智能体模型引用无效')
    }
    ids.add(id)
    return { id, type: 'card', position: { x, y }, data: { kind: type, label, value: value ?? '', modelId: modelId?.toLowerCase() } }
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
      id, type: data.kind, label: data.label, value: data.value, x: position.x, y: position.y,
      ...(data.modelId ? {modelId:data.modelId} : {}),
    })),
    edges: edges.map(({ source, target, sourceHandle }) =>
      sourceHandle ? { source, target, branch: sourceHandle } : { source, target }),
  }
}


export function usesModel(flow: Workflow, defaultMode: string) {
  return flow.nodes.some(n => n.type === 'AGENT' && (n.modelId || defaultMode === 'openai'))
}
