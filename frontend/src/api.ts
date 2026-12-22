import type { Result, Workflow, ToolRef } from './workflow'
let csrf = ''
export async function session() {
  const res = await fetch('/api/session', {cache:'no-store'})
  if (!res.ok) throw new Error('无法连接后端服务')
  const data = await res.json()
  csrf = data.csrf
  return data.username as string | null
}
export async function login(username:string, password:string) {
  await session()
  const res = await fetch('/api/login', {method:'POST', headers:{'X-CSRF-TOKEN':csrf},
    body:new URLSearchParams({username,password})})
  if (!res.ok) throw new Error(res.status === 401 ? '用户名或密码错误' : '登录失败，请重试')
  return session()
}
export async function logout() {
  await session()
  const res = await fetch('/api/logout', {method:'POST',headers:{'X-CSRF-TOKEN':csrf}})
  if (!res.ok) throw new Error('退出失败，请重试')
}


async function request<T>(path: string, data?: unknown): Promise<T> {
  const res = await fetch('/api/' + path, data === undefined ? {} : data instanceof FormData ? {
    method:'POST', headers:{'X-CSRF-TOKEN':csrf}, body:data,
  } : {
    method: 'POST', headers: { 'X-CSRF-TOKEN':csrf, 'Content-Type': 'application/json' }, body: JSON.stringify(data),
  })
  if (res.status === 413) throw new Error('上传过大，每次导入合计不超过 1 MiB')
  if (res.status === 401 || res.status === 403) {
    window.dispatchEvent(new Event('session-expired'))
    throw new Error('登录已过期')
  }
  if (!res.headers.get('content-type')?.includes('application/json')) {
    throw new Error('无法连接后端，请确认 8080 端口的服务已启动')
  }
  const body = await res.json()
  if (!res.ok) throw new Error(body.message || '请求失败，请检查后端日志')
  return body as T
}

export const runtime = () => request<{mode:string}>('runtime')
export type EnvironmentEntry = {name:string;type:import('./workflow').VariableType;description:string;
  sensitive:boolean;value:string|null;version:number}
export const environment=()=>request<EnvironmentEntry[]>('environment')
export const saveEnvironment=(entry:Omit<EnvironmentEntry,'version'>&{expectedVersion?:number})=>
  request<EnvironmentEntry>('environment',entry)
export const deleteEnvironment=(entry:EnvironmentEntry)=>
  request('environment/'+entry.name+'/delete',{expectedVersion:entry.version})
export const validate = (workflow: Workflow) => request<{valid:boolean}>('workflows/validate', workflow)
export const execute = (workflow: Workflow, input: string, workflowId?:string) => request<Result>('runs', {workflow, input, workflowId})

export type Page<T> = { items: T[]; hasNext: boolean }
export type Entry = { id: string; name: string; revision: number; updatedAt: string; archived: boolean }
export type Revision = { revision: number; note: string; createdAt: string; restoredFrom: number | null }
export type Snapshot = Revision & { id: string; workflow: Workflow }
export type Binding = { id: string; revision: number; baseline: string }

export const listWorkflows = (archived: boolean, page: number) =>
  request<Page<Entry>>(`workflows?archived=${archived}&page=${page}`)
export const openWorkflow = (id: string) => request<Snapshot>(`workflows/${id}`)
export const saveWorkflow = (workflow: Workflow, note: string, base?: Binding) =>
  base
    ? request<Snapshot>(`workflows/${base.id}/versions`, { workflow, note, expectedRevision: base.revision })
    : request<Snapshot>('workflows', { workflow, note })
export const versions = (id: string, page: number) =>
  request<Page<Revision & {name:string}>>(`workflows/${id}/versions?page=${page}`)
export const openVersion = (id: string, revision: number) =>
  request<Snapshot>(`workflows/${id}/versions/${revision}`)
export const restoreVersion = (base: Binding, revision: number) =>
  request<Snapshot>(`workflows/${base.id}/versions/${revision}/restore`, { expectedRevision: base.revision })
export const setArchived = (entry: Entry) =>
  request<Entry>(`workflows/${entry.id}/${entry.archived ? 'unarchive' : 'archive'}`, { expectedRevision: entry.revision })

export type Chat = { id:string; title:string; turnCount:number; updatedAt:string } & (
  | { kind:'WORKFLOW'; workflowId:string; workflowName:string; revision:number }
  | { kind:'AGENT'; agentId:string; agentName:string }
)
export type Status = 'WAITING'|'RUNNING'|'SUCCEEDED'|'FAILED'
export type Message = {id:string; turnNumber:number; question:string; answer:string; intermediate?:string; status:Status;
  mode:string; contextSize:number; elapsedMs:number; createdAt:string}
export type Trace = {message:Message; steps:Result['steps']}
type Accepted = {chat:Chat; message:Message}
export const chats = (page:number) => request<Page<Chat>>(`chats?page=${page}`)
export const deleteChat = (chat:Chat) =>
  request<{deleted:boolean}>(`chats/${chat.id}/delete`,{expectedTurn:chat.turnCount})
export const chatHistory = (id:string,before?:number) =>
  request<{chat:Chat; messages:Message[]; hasEarlier:boolean}>(`chats/${id}` + (before ? '?before='+before : ''))
export const trace = (id:string,turn:string) => request<Trace>(`chats/${id}/turns/${turn}`)
export type StreamFrame = {message:Message|null; steps:Trace['steps']}
export const turnEvents = (id:string,turn:string) => new EventSource(`/api/chats/${id}/turns/${turn}/events`)
export const startChat = (workflowId:string,revision:number,input:string) =>
  request<Accepted>('chats',{workflowId,revision,input})
export const startAgentChat = (agentId:string,input:string) =>
  request<Accepted>('chats',{agentId,input})
export const send = (chat:Chat,input:string) =>
  request<Accepted>(`chats/${chat.id}/turns`,{expectedTurn:chat.turnCount,input})

export type ModelProfile = {id:string; name:string; modelName:string; baseUrl:string; enabled:boolean; version:number}
export type ModelEdit = Pick<ModelProfile,'name'|'modelName'|'baseUrl'|'enabled'> & {apiKey:string; expectedVersion?:number}
export const models = () => request<ModelProfile[]>('models')
export const saveModel = (edit:ModelEdit,id?:string) =>
  request<ModelProfile>(id ? 'models/'+id : 'models',edit)
export const testModel = (id:string) => request<{elapsedMs:number}>(`models/${id}/test`,{})
export const deleteModel = (profile:ModelProfile) =>
  request<{deleted:boolean}>(`models/${profile.id}/delete`,{expectedVersion:profile.version})

export type McpTool = {name:string; description:string; inputSchema:Record<string,unknown>}
export type McpServer = {
  id:string; name:string; endpoint:string; transport:'STREAMABLE_HTTP'|'SSE'
  authType:'NONE'|'BEARER'|'X_API_KEY'; enabled:boolean; version:number
  refreshedAt:string|null; tools:McpTool[]
}
export type McpEdit = Pick<McpServer,'name'|'endpoint'|'transport'|'authType'|'enabled'> & {
  token:string; expectedVersion?:number
}
export const mcpServers = () => request<McpServer[]>('mcp/servers')
export const saveMcp = (data:McpEdit,id?:string) =>
  request<McpServer>(id ? 'mcp/servers/'+id : 'mcp/servers',data)
export const refreshMcp = (id:string) => request<McpServer>(`mcp/servers/${id}/refresh`,{})
export const deleteMcp = (server:McpServer) =>
  request<{deleted:boolean}>(`mcp/servers/${server.id}/delete`,{expectedVersion:server.version})

export type Skill = {id:string; name:string; description:string; enabled:boolean; resourceCount:number; version:number}
export type SkillEdit = {markdown:string; resources:Record<string,string>; enabled:boolean; expectedVersion?:number}
export const skills = () => request<Skill[]>('skills')
export const skillDetail = (id:string) =>
  request<{skill:Skill; markdown:string; resources:Record<string,string>}>('skills/'+id)
export const saveSkill = (data:SkillEdit,id?:string) => request<Skill>(id ? 'skills/'+id : 'skills',data)
export const enableSkill = (s:Skill) => request<Skill>('skills/'+s.id+'/enabled',{expectedVersion:s.version,enabled:!s.enabled})
export const deleteSkill = (s:Skill) => request<{deleted:boolean}>('skills/'+s.id+'/delete',{expectedVersion:s.version})
export function importSkills(files:File[]) {
  const form = new FormData()
  for (const file of files) form.append('files',file)
  return request<Skill[]>('skills/import',form)
}

export type AgentConfig = {
  name:string; modelId?:string|null; systemPrompt:string; mcpTools:ToolRef[]; skillIds:string[]; enabled:boolean
}
export type AgentProfile = AgentConfig & {id:string; version:number}
export const agents = () => request<AgentProfile[]>('agents')
export const saveAgent = (config:AgentConfig,original?:AgentProfile) =>
  request<AgentProfile>(original?'agents/'+original.id:'agents',
    {...config,modelId:config.modelId||null,expectedVersion:original?.version})
export const enableAgent = (agent:AgentProfile) =>
  request<AgentProfile>('agents/'+agent.id+'/enabled',{expectedVersion:agent.version,enabled:!agent.enabled})
export const deleteAgent = (agent:AgentProfile) =>
  request<{deleted:boolean}>('agents/'+agent.id+'/delete',{expectedVersion:agent.version})

export const resumeRun = (id:string,nodeId:string,reply:string) =>
  request<Result>('runs/'+id+'/resume',{nodeId,reply})
export const resumeChat = (id:string,turn:string,nodeId:string,reply:string) =>
  request<Accepted>('chats/'+id+'/turns/'+turn+'/resume',{nodeId,reply})
