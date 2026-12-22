import { choose } from './confirmation'
import { test, expect } from '@playwright/test'
import { createServer } from 'node:http'
import { readFile } from 'node:fs/promises'
import { login } from './login'

test('shared agents apply their own models, instructions and grants in runs and chat',async({page},info)=>{
  test.setTimeout(75000)
  const suffix=Date.now().toString()
  const skill='guide-'+suffix
  const first='研判助手'+suffix
  const second='摘要助手'+suffix
  const catalog='台账'+suffix
  const seen:{model:string;prompt:string;tools:string[]}[]=[]
  const calls:string[]=[]
  const inputs:string[][]=[]
  const server=createServer(async(req,res)=>{
    if (req.method!=='POST') {res.writeHead(405).end();return}
    let raw=''
    for await (const chunk of req) raw+=chunk
    const body=JSON.parse(raw)
    const json=(value:unknown)=>res.writeHead(200,{'Content-Type':'application/json'}).end(JSON.stringify(value))
    if (req.url==='/mcp') {
      const {id,method,params}=body
      let result
      if (method==='initialize') result={protocolVersion:params.protocolVersion,capabilities:{tools:{}},serverInfo:{name:'demo',version:'1'}}
      if (method==='tools/list') result={tools:['lookup','other'].map(name=>({name,description:name,inputSchema:{type:'object',properties:{}}}))}
      if (method==='tools/call') {
        calls.push(params.name)
        result={content:[{type:'text',text:'asset-42'}]}
      }
      if (result) json({jsonrpc:'2.0',id,result})
      else res.writeHead(202).end()
      return
    }
    const {model,messages,tools=[]}=body
    const prompt=messages[0].content
    const questions=messages.filter((m:{role:string})=>m.role==='user').map((m:{content:string})=>m.content)
    inputs.push(questions)
    if (questions.at(-1)==='oversize') {
      json({id:'long',object:'chat.completion',created:123,model,
        choices:[{index:0,message:{role:'assistant',content:'x'.repeat(16001)},finish_reason:'stop'}],
        usage:{prompt_tokens:10,completion_tokens:16001,total_tokens:16011}})
      return
    }
    const results=messages.filter((m:{role:string})=>m.role==='tool')
    if (!results.length) seen.push({model,prompt,tools:tools.map((t:{function:{name:string}})=>t.function.name)})
    const lookup=results.length===1
    const call=model==='analysis' && results.length<2
    const ok=results[0]?.content.includes('guide-content') && results[1]?.content.includes('asset-42')
    const message=call ? {role:'assistant',content:null,tool_calls:[{
      id:'call_'+results.length,type:'function',function:{
        name:lookup?'lookup':'load_skill_through_path',
        arguments:JSON.stringify(lookup?{}:{skillId:skill+'_graph',path:'SKILL.md'}),
      },
    }]} : {role:'assistant',content:model==='analysis'?(ok?'verified':'missing'):'summary-'+messages.at(-1).content}
    json({id:'local',object:'chat.completion',created:123,model,
      choices:[{index:0,message,finish_reason:call?'tool_calls':'stop'}],
      usage:{prompt_tokens:10,completion_tokens:3,total_tokens:13}})
  })
  await new Promise<void>(resolve=>server.listen(0,'127.0.0.1',resolve))
  try {
    const addr=server.address()
    if (!addr || typeof addr==='string') throw new Error('missing port')
    const url='http://127.0.0.1:'+addr.port
    await login(page)
    const csrf=(await (await page.request.get('/api/session')).json()).csrf
    const post=async(path:string,data:object,status=201)=>{
      const r=await page.request.post('/api/'+path,{headers:{'X-CSRF-TOKEN':csrf},data})
      expect(r.status(),await r.text()).toBe(status)
      return r.json()
    }
    const profile=await post('mcp/servers',{name:catalog,endpoint:url+'/mcp',transport:'STREAMABLE_HTTP',authType:'NONE',enabled:true})
    const mcp=await post('mcp/servers/'+profile.id+'/refresh',{},200)
    const guide=await post('skills',{markdown:'---\nname: '+skill+'\ndescription: diagnostics\n---\nguide-content',enabled:true})
    const models=[]
    for (const modelName of ['analysis','brief']) models.push(await post('models',{
      name:modelName+suffix,modelName,baseUrl:url+'/v1',apiKey:'local-test-only',enabled:true,
    }))
    await page.reload()
    const button=(name:string)=>page.getByRole('button',{name,exact:true})
    const row=(name:string)=>page.locator('.tiles article').filter({hasText:name})
    await button('智能体管理').click()
    await button('新建智能体').click()
    await page.getByLabel('智能体名称').fill(first)
    await page.locator('#agent-model').selectOption(models[0].id)
    await page.locator('dialog textarea').fill('shared-private-prompt')
    await page.getByRole('checkbox',{name:catalog+' / lookup',exact:true}).check()
    await page.getByRole('checkbox',{name:skill,exact:true}).check()
    await button('保存智能体').click()
    await expect(row(first)).toContainText('MCP 工具 · 1')
    await button('返回画布').click()
    await post('mcp/servers/'+mcp.id+'/delete',{expectedVersion:mcp.version},409)
    await post('skills/'+guide.id+'/delete',{expectedVersion:guide.version},409)
    await post('models/'+models[0].id+'/delete',{expectedVersion:models[0].version},409)
    const flow={version:1,name:'agent-'+suffix,nodes:['START','AGENT','AGENT','END'].map((type,i)=>({
      id:'n'+i,type,label:'node'+i,value:i===1?'discard-inline':i===2?'summary-prompt':'',x:0,y:i*150,
    })),edges:[0,1,2].map(i=>({source:'n'+i,target:'n'+(i+1)}))}
    const file=page.locator('input[type=file]')
    await file.setInputFiles({name:'flow.json',mimeType:'application/json',buffer:Buffer.from(JSON.stringify(flow))})
    await choose(page,'确认替换')
    await page.locator('.card.AGENT').first().click()
    const id=await page.locator('#node-agent option').filter({hasText:first}).getAttribute('value')
    await page.locator('#node-agent').selectOption(id!)
    await expect(page.locator('.agent-preview')).toContainText(skill)
    await page.locator('.card.AGENT').last().click()
    await page.locator('#node-model').selectOption(models[1].id)
    await button('另存为智能体').click()
    await expect(page.locator('dialog textarea')).toHaveValue('summary-prompt')
    await page.getByLabel('智能体名称').fill(second)
    await button('保存并使用').click()
    await expect(page.locator('.agent-preview')).toContainText(second)
    const download=page.waitForEvent('download')
    await button('导出').click()
    const path=info.outputPath('agents.json')
    await (await download).saveAs(path)
    const raw=await readFile(path,'utf8')
    expect(raw).not.toMatch(/shared-private-prompt|discard-inline|summary-prompt|modelId|skillIds|mcpTools/)
    expect(JSON.parse(raw).nodes[1].agentId).toBe(id)
    await file.setInputFiles(path)
    await choose(page,'确认替换')
    await page.reload()
    await button('运行').click()
    await expect(page.locator('.output')).toHaveText('summary-verified',{timeout:20000})
    expect(seen[0].model).toBe('analysis')
    expect(seen[0].prompt).toContain('shared-private-prompt')
    expect(seen[0].tools.sort()).toEqual(['load_skill_through_path','lookup'])
    expect(seen[1]).toMatchObject({model:'brief',tools:[]})
    expect(seen[1].prompt).toContain('summary-prompt')
    expect(seen[1].prompt).not.toContain(skill)
    await expect(page.getByRole('alertdialog')).toHaveCount(0)
    await button('对话').click()
    await page.getByLabel('对话消息').fill('run')
    await button('保存并发送').click()
    await expect(page.locator('.answer')).toContainText('summary-verified',{timeout:20000})
    await expect(page.getByRole('alertdialog')).toHaveCount(0)
    await page.reload()
    await expect(page.locator('.log')).toContainText('智能体 · '+first+' v1')
    await expect(page.locator('.log')).toContainText('智能体 · '+second+' v1')
    await button('流程设计').click()
    await button('智能体管理').click()
    await row(first).getByText('编辑').click()
    await page.locator('dialog textarea').fill('prompt-v2')
    await button('保存智能体').click()
    await expect(row(first)).toContainText('v2')
    await row(first).getByText('删除').click()
    await choose(page,'确认删除')
    await expect(page.getByRole('alert')).toContainText('仍引用')
    await button('返回画布').click()
    await button('运行').click()
    await expect(page.locator('.output')).toHaveText('summary-verified',{timeout:20000})
    expect(seen.at(-2)?.prompt).toContain('prompt-v2')
    expect(calls).toEqual(['lookup','lookup','lookup'])
    await button('对话').click()
    await button('智能体').click()
    await page.getByLabel('选择智能体',{exact:true}).selectOption(id!)
    await page.getByLabel('对话消息').fill('direct')
    await button('发送').click()
    await expect(page.locator('.answer')).toHaveText('verified',{timeout:20000})
    expect(seen.at(-1)?.prompt).toContain('prompt-v2')
    expect(calls).toHaveLength(4)
    await expect(page.getByRole('alertdialog')).toHaveCount(0)
    await page.reload()
    await expect(page.locator('.log details')).toHaveCount(1)
    await expect(page.locator('.log')).toContainText(first+' v2')
    await expect(page.locator('.log')).toContainText('Skill · '+skill)
    await expect(page.locator('.log')).toContainText('MCP · '+catalog+' / lookup')
    await expect(page.locator('.log')).not.toContainText('prompt-v2')
    await page.getByLabel('对话消息').fill('oversize')
    await button('发送').click()
    await expect(page.locator('.answer').last()).toContainText('执行失败',{timeout:15000})
    await page.reload()
    await expect(page.locator('.log details')).toContainText('执行失败')
    await page.getByLabel('对话消息').fill('retry')
    await button('发送').click()
    await expect(page.locator('.answer').nth(2)).toHaveText('verified',{timeout:20000})
    await expect(page.locator('.log')).toContainText('历史上下文 1 轮')
    await expect(page.getByRole('alertdialog')).toHaveCount(0)
    expect(inputs.at(-1)).toEqual(['direct','retry'])
    await button('智能体管理').click()
    await row(first).getByText('停用',{exact:true}).click()
    await choose(page,'确认停用')
    await expect(row(first)).toContainText('已停用')
    await button('返回画布').click()
    await button('校验').click()
    await expect(page.getByRole('status')).toContainText('智能体已停用')
  } finally {
    server.close()
    server.closeAllConnections()
  }
})
