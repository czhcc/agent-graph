import { choose } from './confirmation'
import { login } from './login'
import { test, expect, type Locator } from '@playwright/test'

test.beforeEach(async ({ page }) => {
  await login(page)
  await expect(page.locator('.vue-flow__edge')).toHaveCount(5)
})

test('run both branches, edit, reload, reconnect and round-trip JSON', async ({page}, info) => {
  const button = (name: string) => page.getByRole('button', { name, exact: true })
  const output = page.locator('.output')
  await button('校验').click()
  await expect(page.getByRole('status')).toContainText('校验通过')
  await button('运行').click()
  await expect(output).toContainText('演示回显')
  await expect(page.locator('details')).toHaveCount(4)
  await page.locator('.test textarea').fill('设备异响')
  await button('运行工作流').click()
  await expect(output).toHaveText('待排查 · 设备异响')

  await page.locator('.card.TEMPLATE').click()
  await page.locator('.form textarea').fill('工单 {{input}}')
  await page.reload()
  await expect(page.locator('.card.TEMPLATE')).toContainText('工单 {{input}}')
  await page.locator('.card.TEMPLATE').click()
  await button('删除节点').click()
  await button('校验').click()
  await expect(page.getByRole('status')).toContainText('请连接')
  await page.locator('.item.TEMPLATE').dragTo(page.locator('.canvas'), {
    targetPosition: { x:550, y:440 },
  })
  await page.locator('.form textarea').fill('新工单 {{input}}')

  async function join(from: Locator, to: Locator) {
    const box = (await to.boundingBox())!
    await from.hover()
    await page.mouse.down()
    await page.mouse.move(box.x + box.width/2, box.y + box.height/2, {steps: 20})
    await page.mouse.up()
  }
  await join(page.locator('[data-handleid=no]'), page.locator('.card.TEMPLATE .target'))
  await join(page.locator('.card.TEMPLATE .source'), page.locator('.card.END .target'))
  await expect(page.locator('.vue-flow__edge')).toHaveCount(5)
  await button('试运行').click()
  await page.locator('.test textarea').fill('设备异常')
  await button('运行工作流').click()
  await expect(output).toHaveText('新工单 设备异常')

  const download = page.waitForEvent('download')
  await button('导出').click()
  const path = info.outputPath('export.json')
  await (await download).saveAs(path)
  await button('恢复示例').click()
  await choose(page,'确认替换')
  await expect(page.locator('.card.TEMPLATE')).toContainText('待排查')
  await page.locator('input[type=file]').setInputFiles(path)
  await choose(page,'确认替换')
  await expect(page.locator('.card.TEMPLATE')).toContainText('新工单 {{input}}')
})

test('create a pass-through graph and import a simple Admin layout', async ({page}) => {
  await page.getByTitle('新建工作流').click()
  await choose(page,'确认替换')
  await expect(page.locator('.card')).toHaveCount(2)
  await page.getByRole('button',{name:'运行',exact:true}).click()
  await expect(page.locator('.output')).toHaveText('广州 3 号机组停机，备用设备可用。')
  const nodes = ['Start','LLM','End'].map((type,i) => ({
    type, name:type, id:String(i), position:{x:0,y:i*160},
    config:{node_param:{sys_prompt_content:'概括工单'}},
  }))
  const edges = [{source:'0',target:'1'},{source:'1',target:'2'}]
  await page.locator('input[type=file]').setInputFiles({
    name:'admin.json', mimeType:'application/json', buffer:Buffer.from(JSON.stringify({nodes,edges})),
  })
  await choose(page,'确认替换')
  await page.locator('.card.AGENT').click()
  await expect(page.locator('.form textarea')).toHaveValue('概括工单')
  await page.getByRole('button',{name:'运行',exact:true}).click()
  await expect(page.locator('.output')).toContainText('演示回显')
})
