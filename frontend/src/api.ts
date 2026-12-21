import type { Result, Workflow } from './workflow'

async function request<T>(path: string, data?: unknown): Promise<T> {
  const res = await fetch('/api/' + path, data === undefined ? {} : {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(data),
  })
  if (!res.headers.get('content-type')?.includes('application/json')) {
    throw new Error('无法连接后端，请确认 8080 端口的服务已启动')
  }
  const body = await res.json()
  if (!res.ok) throw new Error(body.message || '请求失败，请检查后端日志')
  return body as T
}

export const runtime = () => request<{mode:string}>('runtime')
export const validate = (workflow: Workflow) => request<{valid:boolean}>('workflows/validate', workflow)
export const execute = (workflow: Workflow, input: string) => request<Result>('runs', {workflow, input})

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
