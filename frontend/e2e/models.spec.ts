import { choose } from './confirmation'
import { test, expect } from '@playwright/test'
import { createServer } from 'node:http'
import { readFile } from 'node:fs/promises'
import { login } from './login'

async function mock(model:string) {
  const inputs:string[] = []
  const server = createServer(async (req,res) => {
    let body = ''
    for await (const chunk of req) body += chunk
    const {model:requested, messages} = JSON.parse(body)
    if (req.url!=='/v1/chat/completions' || requested!==model ||
        req.headers.authorization!=='Bearer local-test-'+model) {
      res.writeHead(400).end()
      return
    }
    const text = messages.at(-1).content
    inputs.push(text)
    res.writeHead(200,{'Content-Type':'application/json'}).end(JSON.stringify({
      id:'mock',object:'chat.completion',created:123,model,
      choices:[{index:0,finish_reason:'stop',message:{role:'assistant',content:model+'-'+text}}],
      usage:{prompt_tokens:2,completion_tokens:3,total_tokens:5},
    }))
  })
  await new Promise<void>(resolve => server.listen(0,'127.0.0.1',resolve))
  const address = server.address()
  if (!address || typeof address==='string') throw new Error('missing server port')
  return {server,inputs,url:'http://127.0.0.1:'+address.port+'/v1'}
}

test('two agent nodes use separate profiles in runs, saved versions and chat', async ({page}, info) => {
  const first = await mock('alpha')
  const second = await mock('beta')
  try {
    await login(page)
    const button = (name:string) => page.getByRole('button',{name,exact:true})
    const suffix = String(Date.now())
    await button('模型管理').click()
    const row = (name:string) => page.locator('.tiles article').filter({hasText:name+suffix})
    for (const [name,url] of [['alpha',first.url],['beta',second.url]]) {
      await button('新增模型').click()
      await page.getByLabel('显示名称').fill(name+suffix)
      await page.getByLabel('模型标识').fill(name)
      await page.getByLabel('服务地址').fill(url)
      await page.getByLabel('API Key').fill('local-test-'+name)
      await button('保存模型').click()
      await row(name).getByText('测试连接').click()
      await expect(page.getByRole('status')).toContainText('连接成功')
      await expect(page.getByRole('alertdialog')).toHaveCount(0)
    }
    await row('alpha').getByText('编辑').click()
    await expect(page.getByLabel('API Key')).toHaveValue('')
    await button('保存模型').click()
    await button('返回画布').click()
    const data = {version:1,name:'两节点模型回归 '+suffix,
      nodes:['START','AGENT','AGENT','END'].map((type,i)=>({
        id:'n'+i,type,label:'节点'+i,value:type==='AGENT'?'处理输入':'',x:0,y:i*150,
      })),edges:[0,1,2].map(i=>({source:'n'+i,target:'n'+(i+1)}))}
    const file = page.locator('input[type=file]')
    await file.setInputFiles({name:'test.json',mimeType:'application/json',buffer:Buffer.from(JSON.stringify(data))})
    await choose(page,'确认替换')
    const ids:string[] = []
    for (const [i,name] of ['alpha','beta'].entries()) {
      await page.locator('.card.AGENT').nth(i).click()
      const option = page.locator('#node-model option').filter({hasText:name+suffix})
      const id = (await option.getAttribute('value'))!
      ids.push(id)
      await page.getByLabel('大模型',{exact:true}).selectOption(id)
    }
    await page.reload()
    await expect(page.locator('.card.AGENT').first()).toContainText('alpha'+suffix)
    await button('试运行').click()
    await page.locator('.test textarea').fill('run')
    await button('运行工作流').click()
    await expect(page.locator('.output')).toHaveText('beta-alpha-run')
    await expect(page.getByRole('alertdialog')).toHaveCount(0)
    const downloaded = page.waitForEvent('download')
    await button('导出').click()
    const path = info.outputPath('with-models.json')
    await (await downloaded).saveAs(path)
    const raw = await readFile(path,'utf8')
    expect(raw).not.toContain('local-test-')
    expect(raw).not.toContain(first.url)
    expect(JSON.parse(raw).nodes.slice(1,3).map(n=>n.modelId)).toEqual(ids)
    await file.setInputFiles(path)
    await choose(page,'确认替换')
    await button('对话').click()
    await page.getByLabel('对话消息').fill('chat')
    await button('保存并发送').click()
    await expect(page.locator('.answer')).toHaveText('beta-alpha-chat')
    await expect(page.getByRole('alertdialog')).toHaveCount(0)
    expect(first.inputs).toEqual(['ping','run','chat'])
    expect(second.inputs).toEqual(['ping','alpha-run','alpha-chat'])
    await page.reload()
    await expect(page.locator('.log')).toContainText('alpha'+suffix+' · alpha')
    await expect(page.locator('.log')).toContainText('beta'+suffix+' · beta')
    await button('流程设计').click()
    await button('模型管理').click()
    await row('alpha').getByText('删除').click()
    await choose(page,'确认删除')
    await expect(page.getByRole('alert')).toContainText('历史版本仍引用')
    await row('alpha').getByText('停用',{exact:true}).click()
    await choose(page,'确认停用')
    await expect(row('alpha')).toContainText('已停用')
    await button('返回画布').click()
    await button('校验').click()
    await expect(page.getByRole('status')).toContainText('模型已停用')
  } finally {
    first.server.close()
    second.server.close()
  }
})
