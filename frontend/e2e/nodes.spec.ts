import { choose } from './confirmation'
import { test, expect } from '@playwright/test'
import { login } from './login'

test('system picker keeps the original question across intent routing, save and chat',async({page})=>{
  await login(page)
  const button=(name:string)=>page.getByRole('button',{name,exact:true})
  const flow={version:1,name:'意图分流',nodes:[
    {id:'s',type:'START',label:'开始',value:'',x:160,y:0},
    {id:'route',type:'CLASSIFY',label:'意图分类',value:'天气,数学计算',x:160,y:134},
    {id:'agent',type:'AGENT',label:'天气助手',value:'回答天气问题',x:0,y:308},
    {id:'math',type:'LLM',label:'大模型',value:'计算',x:320,y:308},
    {id:'end',type:'END',label:'结束',value:'',x:160,y:450},
  ],edges:[
    {source:'s',target:'route'},{source:'route',target:'agent',branch:'yes'},
    {source:'route',target:'math',branch:'no'},{source:'agent',target:'end'},{source:'math',target:'end'},
  ]}
  await page.locator('header input[type=file]').setInputFiles({
    name:'route.json',mimeType:'application/json',buffer:Buffer.from(JSON.stringify(flow))})
  await choose(page,'确认替换')
  for(const kind of ['LLM','AGENT']){
    await page.locator('.card.'+kind).click()
    await button('节点输入插入变量').click()
    const choices=page.getByLabel('节点输入上游变量')
    await expect(choices.locator('optgroup[label="系统变量"] option')).toHaveText([
      /sys.query/,/sys.conversation_id/,/sys.user_id/,/sys.workflow_id/,/sys.run_id/,/sys.turn_number/,
    ])
    await page.getByLabel('允许分支未执行或字段为空').check()
    await choices.selectOption('sys.query')
    await expect(page.getByLabel('节点输入',{exact:true})).toHaveValue('{{sys.query}}')
  }
  await button('试运行').click()
  await page.getByLabel('运行输入').fill('1加1等于几')
  await button('运行工作流').click()
  await expect(page.locator('.output')).toHaveText('【演示回显】1加1等于几')
  await page.locator('.test details').filter({hasText:'意图分类'}).locator('summary').click()
  await expect(page.locator('.test details[open]')).toContainText('数学计算')
  await button('对话').click()
  await page.getByLabel('对话消息').fill('广州天气如何')
  await button('保存并发送').click()
  await expect(page.locator('.answer')).toHaveText('【演示回显】广州天气如何')
  await page.reload()
  await page.getByLabel('对话消息').fill('1加1等于几')
  await button('发送').click()
  await expect(page.locator('.answer').last()).toHaveText('【演示回显】1加1等于几')
})

test('insert a variable, preview rejection, approve and resume a saved turn after refresh', async ({page})=>{
  const button=(name:string)=>page.getByRole('button',{name,exact:true})
  await login(page)
  await expect(page.locator('.item')).toHaveCount(24)
  await page.getByLabel('搜索节点').fill('迭代')
  await expect(page.locator('.item')).toHaveCount(1)
  await page.getByLabel('搜索节点').clear()
  await button('工单审核示例').click()
  await choose(page,'确认替换')
  await page.locator('.card.TEMPLATE').filter({hasText:'生成摘要'}).click()
  const field=page.getByLabel('文本模板',{exact:true})
  await field.fill('工单 · ')
  await button('文本模板插入变量').click()
  const choices=page.getByLabel('文本模板上游变量')
  await expect(choices.locator('option[value="review.output"]')).toHaveCount(0)
  await choices.selectOption('ticket.output')
  await expect(field).toHaveValue('工单 · {{ticket.output}}')
  await button('校验').click()
  await expect(page.getByRole('status')).toContainText('校验通过')
  await button('运行').click()
  await button('驳回').click()
  await expect(page.locator('.output')).toContainText('已驳回')
  await button('对话').click()
  await page.getByLabel('对话消息').fill('水泵告警')
  await button('保存并发送').click()
  await expect(button('通过')).toBeVisible()
  await expect(page.locator('.intermediate')).toContainText('研判 · 【演示回显】水泵告警')
  await page.reload()
  await button('通过').click()
  await expect(page.locator('.answer')).toContainText('请输入跟进人姓名')
  await page.reload()
  await expect(button('继续执行')).toBeVisible()
  await page.getByLabel('对话消息').fill('张工')
  await button('继续执行').click()
  await expect(page.locator('.answer')).toContainText('处理结果 · 张工')
  await expect(page.locator('.answer')).toHaveCount(1)
  await expect(page.locator('.log details')).toHaveCount(10)
  await expect(page.locator('.log details.AGENT')).toHaveCount(1)
})

test('palette opens the correct settings for each added node',async ({page})=>{
  await login(page)
  const panel=page.locator('.inspector .form')
  for (const [kind,field] of Object.entries({
    TEMPLATE:'文本模板', AGENT:'使用智能体', LLM:'系统提示词', CLASSIFY:'两个意图', EXTRACT:'字段名称',
    DOCUMENT:'文档正文', KNOWLEDGE:'知识内容', CONDITION:'比较方式', LOOP:'每轮模板', ITERATE:'每轮模板',
    PARALLEL:'分支去向', JOIN:'汇聚模板', ASSIGN:'变量名', AGGREGATE:'聚合方式', LIST:'处理方式',
    MCP:'调用工具', HTTP:'请求地址', CODE:'SpEL 表达式', INPUT:'补充提示', OUTPUT:'消息内容',
    APPROVAL:'审核内容', SUBFLOW:'已保存的流程',
  })) {
    await page.locator('.item.'+kind).click()
    await expect(panel).toHaveClass(new RegExp(kind))
    await expect(panel).toContainText(field)
    if (!['JOIN','AGGREGATE'].includes(kind)) await expect(panel).not.toContainText('分隔符')
    await page.getByRole('button',{name:'删除节点'}).click()
  }
})
