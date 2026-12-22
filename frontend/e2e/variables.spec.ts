import {expect,test} from '@playwright/test'
import {login} from './login'

test('city example remembers the last city and resets the per-turn topic',async({page})=>{
  await login(page)
  page.on('dialog',d=>d.accept())
  const button=(name:string)=>page.getByRole('button',{name,exact:true})
  await button('城市记忆示例').click()
  await button('变量管理').click()
  await button('会话变量').click()
  await expect(button('编辑 city')).toBeVisible()
  await button('关闭变量管理').click()
  await button('对话').click()
  for(const [i,message] of ['广州','那明天呢','深圳'].entries()) {
    await page.getByLabel('对话消息').fill(message)
    await button(i?'发送':'保存并发送').click()
    await expect(page.locator('.answer').nth(i)).toHaveText('第 '+(i+1)+' 次查询 · '+['广州 · 今天','广州 · 明天','深圳 · 今天'][i])
  }
  await button('变量').click()
  await expect(page.getByLabel('变量详情')).toContainText('记住城市')
})

test('define scoped variables, assign in sequence, round-trip and inspect the next turn',async({page},info)=>{
  await login(page)
  page.on('dialog',d=>d.accept())
  const button=(name:string)=>page.getByRole('button',{name,exact:true})
  const file=page.locator('header input[type=file]')
  const flow={version:1,name:'变量示例',nodes:[
    {id:'start',label:'开始',type:'START',x:0,y:0,value:''},
    {id:'update',label:'更新访问次数',type:'ASSIGN',x:0,y:140,value:'result'},
    {id:'end',label:'结束',type:'END',x:0,y:280,value:''},
  ],edges:[{source:'start',target:'update'},{source:'update',target:'end'}]}
  await file.setInputFiles({name:'variables.json',mimeType:'application/json',buffer:Buffer.from(JSON.stringify(flow))})
  await page.locator('.card.ASSIGN').waitFor()
  await button('变量管理').click()
  const dialog=page.getByRole('dialog',{name:'变量管理'})
  const add=async(name:string,type:string,value:string,global=false)=>{
    await dialog.getByLabel('变量名称').fill(name)
    await dialog.getByLabel('数据类型').selectOption(type)
    await dialog.getByLabel(global?'变量值':'默认值').fill(value)
    await button(global?'保存环境变量':'保存变量').click()
    await expect(button('编辑 '+name)).toBeVisible()
  }
  await add('title','String','访问')
  await button('会话变量').click()
  await add('count','Number','0')
  await button('环境变量').click()
  const region='region'+Date.now()
  await add(region,'String','广州',true)
  await button('关闭变量管理').click()
  await page.locator('.card.ASSIGN').click()
  await button('指定变量赋值').click()
  await page.getByLabel('赋值目标').selectOption('conversation.count')
  await page.getByLabel('赋值操作').selectOption('ADD')
  await button('添加操作').click()
  await page.getByLabel('赋值操作').last().selectOption('APPEND')
  await page.getByLabel('赋值内容',{exact:true}).last().fill('第')
  await button('赋值内容插入变量').last().click()
  await page.getByLabel('赋值内容上游变量').selectOption('conversation.count')
  await page.locator('.card.END').click()
  for(const key of ['env.'+region,'vars.title']){
    await button('最终输出插入变量').click()
    await page.getByLabel('最终输出上游变量').selectOption(key)
  }
  await expect(page.getByLabel('最终输出',{exact:true})).toHaveValue('{{env.'+region+'}}{{vars.title}}')
  const download=page.waitForEvent('download')
  await button('导出').click()
  const path=info.outputPath('variables.json')
  await (await download).saveAs(path)
  await file.setInputFiles(path)
  await page.reload()
  await button('运行').click()
  await expect(page.locator('.output')).toHaveText('广州访问第1')
  await expect(page.locator('.variables')).toContainText('数值累加')
  await button('对话').click()
  await page.getByLabel('对话消息').fill('开始')
  await button('保存并发送').click()
  await expect(page.locator('.answer')).toHaveText('广州访问第1')
  await page.reload()
  await page.getByLabel('对话消息').fill('下一轮')
  await button('发送').click()
  await expect(page.locator('.answer').last()).toHaveText('广州访问第2')
  await button('变量').click()
  const log=page.getByLabel('变量详情')
  await expect(log).toContainText('更新访问次数')
  await expect(log.locator('.diff').first()).toHaveText('修改前1修改后2')
  await page.locator('.inspect').first().click()
  await expect(log.locator('.diff').first()).toHaveText('修改前0修改后1')
})
