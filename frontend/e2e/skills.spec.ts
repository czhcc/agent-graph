import { choose } from './confirmation'
import { test, expect } from '@playwright/test'
import { createServer } from 'node:http'
import { readFile } from 'node:fs/promises'
import { login } from './login'

test('import and edit skills, load only node grants and persist skill traces', async ({page},info)=>{
  test.setTimeout(70000)
  const suffix=String(Date.now())
  const a='diagnosis-'+suffix, b='brief-'+suffix, c='review-'+suffix
  const markdown=(name:string,body:string)=>'---\nname: '+name+'\ndescription: guide for '+name+'\n---\n'+body
  const initial:string[]=[]
  const results:string[]=[]
  const server=createServer(async(req,res)=>{
    let body=''
    for await (const chunk of req) body+=chunk
    const request=JSON.parse(body)
    const last=request.messages.at(-1)
    const first=request.messages[0].content.includes('first-agent')
    const reply=last.role==='tool'
    if (!reply) initial.push(JSON.stringify(request))
    else results.push(last.content)
    // Deliberately ask both nodes for A. Only the first node can load it.
    const message=reply ? {role:'assistant',content:first?'step-one':'step-two'} : {
      role:'assistant',content:null,tool_calls:[{id:'call_1',type:'function',
        function:{name:'load_skill_through_path',arguments:JSON.stringify({skillId:a+'_graph',path:'SKILL.md'})}}],
    }
    res.writeHead(200,{'Content-Type':'application/json'}).end(JSON.stringify({
      id:'local',model:'fixture',object:'chat.completion',created:123,
      choices:[{index:0,message,finish_reason:reply?'stop':'tool_calls'}],
      usage:{prompt_tokens:12,completion_tokens:3,total_tokens:15},
    }))
  })
  await new Promise<void>(resolve=>server.listen(0,'127.0.0.1',resolve))
  try {
    const addr=server.address()
    if (!addr || typeof addr==='string') throw new Error('missing test port')
    const button=(name:string)=>page.getByRole('button',{name,exact:true})
    const row=(name:string)=>page.locator('.tiles article').filter({hasText:name})
    const check=(name:string)=>page.getByRole('checkbox',{name,exact:true})
    await login(page)
    await button('Skill 管理').click()
    const chooser=page.waitForEvent('filechooser')
    await button('导入 Skill').click()
    await (await chooser).setFiles([a,b].map(name=>({
      name:name+'.md',mimeType:'text/markdown',buffer:Buffer.from(markdown(name,'original-body')),
    })))
    await expect(row(b)).toBeVisible()
    await row(a).getByText('编辑').click()
    await page.getByLabel('SKILL.md',{exact:true}).fill(markdown(a,'edited-private-body'))
    await button('保存 Skill').click()
    await expect(row(a)).toContainText('v2')
    await button('新建 Skill').click()
    await page.getByLabel('SKILL.md',{exact:true}).fill(markdown(c,'review-body'))
    await button('关闭编辑').click()
    await choose(page,'取消')
    await expect(page.getByLabel('SKILL.md',{exact:true})).toHaveValue(markdown(c,'review-body'))
    await button('保存 Skill').click()
    await expect(row(c)).toBeVisible()
    await button('返回画布').click()
    await button('模型管理').click()
    await button('新增模型').click()
    await page.getByLabel('显示名称').fill('技能模型'+suffix)
    await page.getByLabel('模型标识').fill('fixture')
    await page.getByLabel('服务地址').fill('http://127.0.0.1:'+addr.port+'/v1')
    await page.getByLabel('API Key').fill('local')
    await button('保存模型').click()
    await expect(row('技能模型'+suffix)).toBeVisible()
    await button('返回画布').click()
    const flow={version:1,name:'skills '+suffix,nodes:['START','AGENT','AGENT','END'].map((type,i)=>({
      id:'n'+i,type,label:'node'+i,value:i===1?'first-agent':i===2?'second-agent':'',x:0,y:i*150,
    })),edges:[0,1,2].map(i=>({source:'n'+i,target:'n'+(i+1)}))}
    const file=page.locator('input[type=file]')
    await file.setInputFiles({name:'nodes.json',mimeType:'application/json',buffer:Buffer.from(JSON.stringify(flow))})
    await choose(page,'确认替换')
    for (const i of [0,1]) {
      await page.locator('.card.AGENT').nth(i).click()
      const option=page.locator('#node-model option').filter({hasText:'技能模型'+suffix})
      await page.locator('#node-model').selectOption((await option.getAttribute('value'))!)
      if (i===0) {
        await check(a).check()
        await check(c).check()
      } else {
        await expect(check(a)).not.toBeChecked()
        await check(b).check()
      }
    }
    const download=page.waitForEvent('download')
    await button('导出').click()
    const path=info.outputPath('workflow.json')
    await (await download).saveAs(path)
    const raw=await readFile(path,'utf8')
    expect(raw).not.toContain('edited-private-body')
    expect(JSON.parse(raw).nodes[1].skillIds).toHaveLength(2)
    await file.setInputFiles(path)
    await choose(page,'确认替换')
    await page.reload()
    await button('运行').click()
    await expect(page.locator('.output')).toContainText('step-two',{timeout:18000})
    expect(initial).toHaveLength(2)
    expect(initial[0]).toContain('load_skill_through_path')
    expect(initial[0]).toContain(a+'_graph')
    expect(initial[0]).toContain(c+'_graph')
    expect(initial[0]).not.toContain(b+'_graph')
    expect(initial[1]).toContain(b+'_graph')
    expect(initial[1]).not.toContain(a+'_graph')
    expect(initial.join()).not.toContain('edited-private-body')
    expect(results[0]).toContain('edited-private-body')
    expect(results[1]).not.toContain('edited-private-body')
    await button('对话').click()
    await page.getByLabel('对话消息').fill('test')
    await button('保存并发送').click()
    await expect(page.locator('.answer')).toContainText('step-two',{timeout:18000})
    await page.reload()
    await expect(page.locator('.log .timeline .SKILL.SUCCEEDED')).toContainText('Skill · '+a+' v2 / SKILL.md · 已加载')
    await button('流程设计').click()
    await button('Skill 管理').click()
    await row(a).getByText('删除').click()
    await choose(page,'确认删除')
    await expect(page.getByRole('alert')).toContainText('仍引用')
    await row(a).getByText('停用',{exact:true}).click()
    await choose(page,'确认停用')
    await expect(row(a)).toContainText('已停用')
    await button('返回画布').click()
    await button('校验').click()
    await expect(page.getByRole('status')).toContainText('Skill 已停用')
  } finally {
    server.close()
    server.closeAllConnections()
  }
})
