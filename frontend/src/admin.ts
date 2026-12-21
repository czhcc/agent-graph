import type { Workflow } from './workflow'

// SAA Admin IBizFlowData and its app-detail wrapper. This is a one-way layout
// migration, deliberately separate from the executable Agent Graph schema.
type AdminGraph = {
  nodes: Array<{
    id: string
    name: string
    type: string
    position: { x: number; y: number }
    config?: { node_param?: { sys_prompt_content?: string } }
  }>
  edges: Array<{ source: string; target: string }>
}

export function migrateAdmin(raw: string): Workflow {
  const app = JSON.parse(raw)
  const graph: AdminGraph = typeof app.config === 'string' ? JSON.parse(app.config) : app.config ?? app
  if (!Array.isArray(graph?.nodes) || !Array.isArray(graph.edges) || graph.nodes.length > 32 || graph.edges.length > 64) {
    throw new Error('无法读取 Admin 画布数据')
  }
  const ids = new Map<string, string>()
  const types = new Map([['Start', 'START'], ['LLM', 'AGENT'], ['End', 'END']] as const)
  const nodes = graph.nodes.map((node, index) => {
    if (typeof node.id !== 'string' || !node.id || ids.has(node.id)) throw new Error('Admin 节点 ID 无效')
    const type = types.get(node.type as 'Start' | 'LLM' | 'End')
    if (!type) throw new Error('暂不支持迁移 Admin 节点 ' + node.type)
    const id = 'admin' + (index + 1)
    ids.set(node.id, id)
    return { id, type, label: node.name, x: node.position.x, y: node.position.y,
      value: type === 'AGENT' ? (node.config?.node_param?.sys_prompt_content ?? '') : '' }
  })
  const resolve = (key: string) => {
    const id = ids.get(key)
    if (!id) throw new Error('Admin 连线引用了未知节点')
    return id
  }
  const edges = graph.edges.map(e => ({ source: resolve(e.source), target: resolve(e.target) }))
  return { version: 1, name: app.name || 'Admin 导入草稿', nodes, edges }
}
