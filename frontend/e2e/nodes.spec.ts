import { test, expect } from '@playwright/test'
import { login } from './login'

test('insert a variable, preview rejection, approve and resume a saved turn after refresh', async ({page})=>{
  const button=(name:string)=>page.getByRole('button',{name,exact:true})
  await login(page)
  page.on('dialog', d=>d.accept())
  await expect(page.locator('.item')).toHaveCount(24)
  await page.getByLabel('搜索节点').fill('迭代')
  await expect(page.locator('.item')).toHaveCount(1)
  await page.getByLabel('搜索节点').clear()
  await button('工单审核示例').click()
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
