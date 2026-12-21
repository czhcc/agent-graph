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
