import {test, expect} from '@playwright/test'
import {createServer} from 'node:http'
import {login} from './login'

function gate() {
  let release!:()=>void
  const wait=new Promise<void>(resolve=>{release=resolve})
  return {wait,release}
}

test('stream agent and workflow Markdown before completion, reconnect and replay tool details',async({page})=>{
  test.setTimeout(65000)
  const tool=gate(), direct=gate(), workflow=gate()
  const skillName="stream-guide-"+Date.now()
  let toolCalls=0
  const modes:boolean[]=[]
  const server=createServer(async(req,res)=>{
    if(req.method!=='POST') {res.writeHead(405).end();return}
    let raw=''
    for await(const part of req) raw+=part
    const body=JSON.parse(raw)
    if(req.url==='/mcp') {
      const {method,id,params}=body
      let result
      if(method==='initialize') result={protocolVersion:params.protocolVersion,capabilities:{tools:{}},serverInfo:{name:'stream',version:'1'}}
      if(method==='tools/list') result={tools:[{name:'lookup',description:'读取设备状态',inputSchema:{type:'object',
        properties:{asset:{type:'string'},apiKey:{type:'string'}}}}]}
      if(method==='tools/call') {
        toolCalls++
        await tool.wait
        result={content:[{type:'text',text:'{"state":"已停机","password":"hidden-output","text":"Authorization: Bearer hidden-header"}'}]}
      }
      if(result) res.writeHead(200,{'Content-Type':'application/json'}).end(JSON.stringify({jsonrpc:'2.0',id,result}))
      else res.writeHead(202).end()
      return
    }
    modes.push(body.stream)
    res.writeHead(200,{'Content-Type':'text/event-stream','Cache-Control':'no-cache'})
    const chunk=(delta:object,finish_reason:string|null=null)=>res.write('data: '+JSON.stringify({
      id:'fixture',created:123,model:body.model,object:'chat.completion.chunk',choices:[{index:0,delta,finish_reason}],
    })+'\n\n')
    const toolsUsed=body.messages.filter((m:{role:string})=>m.role==='tool').length
    if(body.tools?.length && toolsUsed<2) {
      const name=toolsUsed?'lookup':'load_skill_through_path'
      const args=toolsUsed?{asset:'unit-7',apiKey:'hidden-input'}:{skillId:skillName+'_graph',path:'SKILL.md'}
      chunk({role:'assistant',tool_calls:[{index:0,id:'call'+toolsUsed,type:'function',function:{name,
        arguments:JSON.stringify(args)}}]})
      chunk({},'tool_calls')
    } else {
      chunk({role:'assistant',reasoning_content:'private-reasoning',content:'## 结果\n\n**首段**'})
      await (toolsUsed?direct:workflow).wait
      chunk({content:'完成\n\n|设备|状态|\n|---|---|\n|7|停机|\n\n~~~js\nlet n = 7\n~~~\n\n<script>bad()</script> [链接](javascript:bad) ![图](https://invalid.test/x)'})
      chunk({},'stop')
      res.write('data: '+JSON.stringify({id:'fixture',object:'chat.completion.chunk',model:body.model,choices:[],
        usage:{prompt_tokens:102,completion_tokens:26,total_tokens:128}})+'\n\n')
    }
    res.end('data: [DONE]\n\n')
  })
  await new Promise<void>(resolve=>server.listen(0,'127.0.0.1',resolve))
  try {
    const addr=server.address()
    if (!addr||typeof addr==='string') throw Error()
    const base='http://127.0.0.1:'+addr.port
    const suffix=Date.now()
    const click=(name:string)=>page.getByRole('button',{name,exact:true}).click()
    await login(page)
    page.on('dialog',d=>d.accept())
    const csrf=(await (await page.request.get('/api/session')).json()).csrf
    const post=async(path:string,data:object)=>{
      const response=await page.request.post('/api/'+path,{headers:{'X-CSRF-TOKEN':csrf},data})
      expect(response.ok(),await response.text()).toBeTruthy()
      return response.json()
    }
    const model=await post('models',{name:'流式模型'+suffix,modelName:'test-stream',baseUrl:base+'/v1',apiKey:'fixture',enabled:true})
    const mcp=await post('mcp/servers',{name:'资产服务'+suffix,endpoint:base+'/mcp',transport:'STREAMABLE_HTTP',authType:'NONE',enabled:true})
    await post('mcp/servers/'+mcp.id+'/refresh',{})
    const skill=await post('skills',{markdown:'---\nname: '+skillName+'\ndescription: 查看设备状态\n---\ninternal-body',enabled:true})
    const agent=await post('agents',{name:'设备助手'+suffix,modelId:model.id,enabled:true,systemPrompt:'internal-prompt',
      mcpTools:[{serverId:mcp.id,name:'lookup'}],skillIds:[skill.id]})
    const flow=await post('workflows',{workflow:{version:1,name:'流式工作流'+suffix,
      nodes:['START','LLM','END'].map((type,i)=>({id:'n'+i,type,label:type,value:type==='LLM'?'回答':'',
        modelId:type==='LLM'?model.id:undefined,x:0,y:i*110})),edges:[{source:'n0',target:'n1'},{source:'n1',target:'n2'}]}})
    let streams=0
    page.on('response',r=>{if(r.url().endsWith('/events')&&r.headers()['content-type']?.includes('text/event-stream'))streams++})
    await click('对话')
    await click('智能体')
    await page.getByLabel('选择智能体').selectOption(agent.id)
    await page.getByLabel('对话消息').fill('查设备')
    await click('发送')
    const log=page.locator('.log')
    await expect(log.locator('.timeline .MCP.RUNNING')).toContainText('unit-7',{timeout:12000})
    await expect(page.getByRole('button',{name:'删除对话：查设备'}).first()).toBeDisabled()
    const chatId=await page.evaluate(()=>sessionStorage.getItem('agent-graph.chat'))
    const deletion=await page.request.post('/api/chats/'+chatId+'/delete',{
      headers:{'X-CSRF-TOKEN':csrf},data:{expectedTurn:1}
    })
    expect(deletion.status()).toBe(409)
    await expect(log.locator('.timeline .SKILL.SUCCEEDED')).toContainText(skillName+' v1 / SKILL.md')
    await expect(log).not.toContainText(/hidden-input|internal-body/)
    tool.release()
    const partial=page.locator('.answer.streaming strong')
    await expect(partial).toHaveText('首段')
    await expect(log.locator('.timeline .MCP.SUCCEEDED')).toContainText('已停机')
    await expect(log.locator('.timeline .MODEL.RUNNING')).toHaveCount(1)
    await expect(log).not.toContainText('hidden-output')
    await page.reload()
    await expect(partial).toHaveText('首段')
    expect(streams).toBeGreaterThanOrEqual(2)
    expect(toolCalls).toBe(1)
    direct.release()
    await expect(page.locator('.answer table td').last()).toHaveText('停机')
    await expect(page.locator('.answer pre code')).toContainText('let n = 7')
    await expect(page.locator('.answer script,.answer a,.answer img')).toHaveCount(0)
    await page.reload()
    await expect(log.locator('.timeline .MODEL.SUCCEEDED')).toHaveCount(3)
    await expect(log).toContainText('已停机')
    await expect(log).toContainText('102 / 输出 26')
    await expect(page.locator('.room')).not.toContainText(/hidden-input|hidden-output|hidden-header|private-reasoning|internal-prompt|internal-body/)
    await click('新对话')
    await click('工作流')
    await page.getByLabel('选择工作流').selectOption(flow.id)
    await page.getByLabel('对话消息').fill('问工作流')
    await click('发送')
    await expect(partial).toHaveText('首段')
    await expect(log.locator('.timeline .MODEL.RUNNING')).toHaveCount(1)
    workflow.release()
    await expect(page.locator('.answer table td').last()).toHaveText('停机')
    await expect(page.locator('.answer h2')).toHaveText('结果')
    await expect(log.locator('.timeline .MODEL.SUCCEEDED')).toHaveCount(1)
    expect(modes).toEqual([true,true,true,true])
  } finally {
    tool.release();direct.release();workflow.release()
    server.close()
    server.closeAllConnections()
  }
})
