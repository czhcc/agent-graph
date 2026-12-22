import { choose } from './confirmation'
import { test, expect } from '@playwright/test'
import { createServer, type ServerResponse } from 'node:http'
import { readFile } from 'node:fs/promises'
import { login } from './login'

async function fixture(name:string, sse:boolean) {
  const sessions = new Map<string,ServerResponse>()
  const calls:string[] = []
  const offered:string[][] = []
  const state = {down:false,removed:false}
  let session = 0
  const server = createServer(async (req,res) => {
    const url = new URL(req.url!, 'http://localhost')
    function json(data:unknown) {
      res.writeHead(200,{'Content-Type':'application/json'}).end(JSON.stringify(data))
    }
    const model = url.pathname === '/v1/chat/completions'
    if (!model && (state.down || (sse ? req.headers['x-api-key']!=='fixture-B' :
        req.headers.authorization!=='Bearer fixture-A'))) {
      res.writeHead(401).end()
      return
    }
    if (sse && req.method==='GET' && url.pathname==='/sse') {
      const id = String(++session)
      sessions.set(id,res)
      res.writeHead(200,{'Content-Type':'text/event-stream','Cache-Control':'no-cache'})
      res.write('event: endpoint\ndata: /send?session='+id+'\n\n')
      res.on('close',()=>sessions.delete(id))
      return
    }
    if (req.method!=='POST') { res.writeHead(405).end(); return }
    let body = ''
    for await (const chunk of req) body += chunk
    const data = JSON.parse(body)
    if (model) {
      const tools = (data.tools ?? []).map(t=>t.function)
      const last = data.messages.at(-1)
      const reply = last.role==='tool'
      if (!reply) offered.push(tools.map(t=>t.description))
      const message = reply ? {role:'assistant',content:'result:'+last.content} : {
        role:'assistant',content:null,tool_calls:tools.map((t,i)=>({
          id:'call_'+i,type:'function',function:{name:t.name,arguments:'{"q":"test"}'},
        })),
      }
      json({id:'mock',object:'chat.completion',created:123,model:'fixture',
        choices:[{index:0,finish_reason:reply?'stop':'tool_calls',message}],
        usage:{prompt_tokens:4,completion_tokens:3,total_tokens:7}})
      return
    }
    const {id,method,params} = data
    let result
    if (method==='initialize') {
      result = {protocolVersion:params.protocolVersion,capabilities:{tools:{}},serverInfo:{name,version:'1'}}
    } else if (method==='tools/list') {
      const second = params?.cursor === 'next'
      result = {tools:[{name:second?'lookup':'not_selected',description:'query-'+name,
        inputSchema:{type:'object',properties:{q:{type:'string'}},required:['q']}}],
        ...(second || state.removed ? {} : {nextCursor:'next'})}
    } else if (method==='tools/call') {
      calls.push(params.name+':'+params.arguments.q)
      result = sse ? {content:[],structuredContent:{reply:'answer-'+name}} : {content:[{type:'text',text:'answer-'+name}]}
    }
    if (sse || !result) res.writeHead(202).end()
    if (!result) return
    const response = {jsonrpc:'2.0',id,result}
    if (!sse) json(response)
    else sessions.get(url.searchParams.get('session')!)?.write('event: message\ndata: '+JSON.stringify(response)+'\n\n')
  })
  await new Promise<void>(resolve=>server.listen(0,'127.0.0.1',resolve))
  const address = server.address()
  if (!address || typeof address==='string') throw new Error('missing port')
  return {calls,offered,state,url:'http://127.0.0.1:'+address.port,
    close(){server.close();server.closeAllConnections()}}
}

test('discover paged HTTP and SSE tools, scope by node and disambiguate duplicate names', async ({page},info) => {
  test.setTimeout(80000)
  const a = await fixture('A',false)
  const b = await fixture('B',true)
  try {
    await login(page)
    const suffix = String(Date.now())
    const button = (name:string) => page.getByRole('button',{name,exact:true})
    const row = (name:string) => page.locator('.tiles article').filter({hasText:name+suffix})
    await button('MCP 服务').click()
    for (const [name,url,transport,auth] of [['A',a.url+'/mcp','STREAMABLE_HTTP','BEARER'],['B',b.url+'/sse','SSE','X_API_KEY']]) {
      await button('新增服务').click()
      await page.getByLabel('服务名称').fill(name+suffix)
      await page.getByLabel('传输协议').selectOption(transport)
      await page.getByLabel('服务地址').fill(url)
      await page.getByLabel('认证方式').selectOption(auth)
      await page.getByLabel('认证凭证').fill('fixture-'+name)
      await button('保存服务').click()
      await expect(row(name)).toContainText('工具列表（2）',{timeout:18000})
      await row(name).locator('summary').first().click()
      await row(name).getByText('lookup',{exact:true}).click()
      await expect(row(name).locator('pre').last()).toContainText('required')
    }
    expect([...a.calls,...b.calls]).toHaveLength(0)
    await row('A').getByText('编辑').click()
    await expect(page.getByLabel('认证凭证')).toHaveValue('')
    await button('取消').click()
    await button('返回画布').click()
    await button('模型管理').click()
    await button('新增模型').click()
    await page.getByLabel('显示名称').fill('工具模型'+suffix)
    await page.getByLabel('模型标识').fill('fixture')
    await page.getByLabel('服务地址').fill(a.url+'/v1')
    await page.getByLabel('API Key').fill('local')
    await button('保存模型').click()
    await expect(page.locator('.tiles article').filter({hasText:'工具模型'+suffix})).toBeVisible()
    await button('返回画布').click()
    const flow = {version:1,name:'MCP regression '+suffix,nodes:['START','AGENT','AGENT','END'].map((type,i)=>({
      id:'n'+i,type,label:'node'+i,value:type==='AGENT'?'query':'',x:0,y:i*150,
    })),edges:[0,1,2].map(i=>({source:'n'+i,target:'n'+(i+1)}))}
    const file = page.locator('input[type=file]')
    await file.setInputFiles({name:'agents.json',mimeType:'application/json',buffer:Buffer.from(JSON.stringify(flow))})
    await choose(page,'确认替换')
    const tool = (name:string)=>page.getByLabel(name+suffix+' / lookup',{exact:true})
    for (const i of [0,1]) {
      await page.locator('.card.AGENT').nth(i).click()
      const option = page.locator('#node-model option').filter({hasText:'工具模型'+suffix})
      await page.locator('#node-model').selectOption((await option.getAttribute('value'))!)
      await tool('B').check()
      if (i===0) {
        const service=page.getByLabel('筛选 MCP 服务')
        await service.selectOption((await service.locator('option').filter({hasText:'A'+suffix}).getAttribute('value'))!)
        await expect(tool('B')).toHaveCount(0)
        await tool('A').check()
        await service.selectOption('')
        await expect(tool('B')).toBeChecked()
      }
      else await expect(tool('A')).not.toBeChecked()
    }
    const download = page.waitForEvent('download')
    await button('导出').click()
    const path = info.outputPath('tools.json')
    await (await download).saveAs(path)
    const raw = await readFile(path,'utf8')
    expect(raw).not.toContain('fixture-')
    expect(raw).not.toContain(a.url)
    expect(JSON.parse(raw).nodes[1].mcpTools).toHaveLength(2)
    await file.setInputFiles(path)
    await choose(page,'确认替换')
    await page.reload()
    await button('运行').click()
    await expect(page.locator('.output')).toContainText('answer-B',{timeout:25000})
    expect(a.calls).toEqual(['lookup:test'])
    expect(b.calls).toEqual(['lookup:test','lookup:test'])
    expect(a.offered.map(x=>x.length)).toEqual([2,1])
    expect(a.offered[1][0]).toContain('B'+suffix)
    expect(JSON.stringify(a.offered)).not.toContain('not_selected')
    await button('对话').click()
    await page.getByLabel('对话消息').fill('run it')
    await button('保存并发送').click()
    await expect(page.locator('.answer')).toContainText('answer-B',{timeout:25000})
    await page.reload()
    await expect(page.locator('.log')).toContainText('MCP · A'+suffix+' / lookup · 成功')
    await expect(page.locator('.log')).toContainText('MCP · B'+suffix+' / lookup · 成功')
    await button('流程设计').click()
    await button('MCP 服务').click()
    await row('A').getByText('停用',{exact:true}).click()
    await choose(page,'取消')
    await expect(row('A').getByText('停用',{exact:true})).toBeVisible()
    await row('A').getByText('删除').click()
    await choose(page,'确认删除')
    await expect(page.getByRole('alert')).toContainText('工作流版本仍引用')
    a.state.down = true
    await row('A').getByText('刷新工具').click()
    await expect(page.getByRole('alert')).toContainText('获取工具失败',{timeout:15000})
    await expect(row('A')).toContainText('工具列表（2）')
    a.state.down = false
    a.state.removed = true
    await row('A').getByText('刷新工具').click()
    await expect(row('A')).toContainText('工具列表（1）')
    await button('返回画布').click()
    await button('校验').click()
    await expect(page.getByRole('status')).toContainText('工具不可用')
  } finally {a.close(); b.close()}
})

test('direct MCP node passes escaped variables without a model', async ({page})=>{
  const f=await fixture('direct',false)
  try {
    await login(page)
    const {csrf}=await (await page.request.get('/api/session')).json()
    const res=await page.request.post('/api/mcp/servers',{headers:{'X-CSRF-TOKEN':csrf},data:{
      name:'direct-'+Date.now(),endpoint:f.url+'/mcp',transport:'STREAMABLE_HTTP',authType:'BEARER',token:'fixture-A',enabled:true,
    }})
    expect(res.ok()).toBeTruthy()
    const serverId=(await res.json()).id
    const refreshed=await page.request.post('/api/mcp/servers/'+serverId+'/refresh',{headers:{'X-CSRF-TOKEN':csrf},data:{}})
    expect(refreshed.ok()).toBeTruthy()
    await page.reload()
    const flow={version:1,name:'直连',nodes:['START','MCP','END'].map((type,i)=>({
      id:'n'+i,type,label:type,value:i===1?'{"q":"{{input}}"}':'',x:0,y:i*135,
      mcpTools:i===1?[{serverId,name:'lookup'}]:[],
    })),edges:[0,1].map(i=>({source:'n'+i,target:'n'+(i+1)}))}
    await page.locator('header input[type=file]').setInputFiles({name:'direct.json',mimeType:'application/json',buffer:Buffer.from(JSON.stringify(flow))})
    await choose(page,'确认替换')
    await page.getByRole('button',{name:'试运行',exact:true}).click()
    await page.getByLabel('运行输入').fill('设备"A"')
    await page.getByRole('button',{name:'运行工作流'}).click()
    await expect(page.locator('.output')).toHaveText('answer-direct')
    expect(f.calls).toEqual(['lookup:设备"A"'])
    expect(f.offered).toHaveLength(0)
  } finally {f.close()}
})
