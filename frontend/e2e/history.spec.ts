import { choose } from './confirmation'
import { login } from './login'
import { test, expect, type Page } from '@playwright/test'

const button = (page: Page, name: string) => page.getByRole('button', { name, exact:true })
async function save(page: Page, note: string) {
  await button(page, '保存版本').click()
  await page.locator('dialog textarea').fill(note)
  await button(page, '确认保存').click()
}

test('save, reopen from another browser, handle conflicts, restore and archive', async ({page, browser}) => {
  await login(page)
  const name = '版本回归 ' + Date.now()
  await page.getByLabel('工作流名称').fill(name)
  await save(page, '首版')
  await expect(page.getByTitle('版本历史')).toHaveText('V1')
  await page.reload()
  await expect(page.getByTitle('版本历史')).toHaveText('V1')

  const other = await browser.newPage()
  await login(other,page.url())
  await button(other, '工作流库').click()
  await other.locator('article').filter({hasText:name}).getByText('打开').click()
  await expect(other.getByLabel('工作流名称')).toHaveValue(name)
  await page.getByLabel('工作流名称').fill(name + ' 修改')
  await save(page, '更新名称')
  await expect(page.getByTitle('版本历史')).toHaveText('V2')

  await other.getByLabel('工作流名称').fill('另一个窗口的草稿')
  await save(other, '并发提交')
  await expect(other.getByRole('alert')).toContainText('工作流状态已变化')
  await button(other, '关闭').click()
  await expect(other.getByLabel('工作流名称')).toHaveValue('另一个窗口的草稿')
  await other.close()

  await page.getByTitle('版本历史').click()
  await button(page, '查看 V1').click()
  await expect(page.locator('pre')).toContainText(name)
  await button(page, '恢复为新版本').click()
  await choose(page,'确认恢复')
  await expect(page.getByTitle('版本历史')).toHaveText('V3')
  await expect(page.getByLabel('工作流名称')).toHaveValue(name)
  await page.getByTitle('版本历史').click()
  await expect(page.locator('article')).toHaveCount(3)
  await expect(page.locator('article').first()).toContainText('恢复自 V1')
  await expect(page.locator('article').nth(1)).toContainText('更新名称')
  await button(page,'关闭').click()
  await button(page,'运行').click()
  await expect(page.locator('.output')).toContainText('演示回显')

  await button(page,'工作流库').click()
  const entry = page.locator('article').filter({hasText:name})
  await entry.getByTitle('归档').click()
  await choose(page,'确认归档')
  await expect(entry).toHaveCount(0)
  await button(page,'已归档').click()
  await entry.getByTitle('取消归档').click()
  await expect(entry).toHaveCount(0)
  await button(page,'使用中').click()
  await entry.getByText('打开').click()
  await choose(page,'确认替换')
  await expect(page.getByTitle('版本历史')).toHaveText('V3')
})
