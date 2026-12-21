import { expect, type Page } from '@playwright/test'

export async function login(page:Page, url='/') {
  await page.goto(url)
  await page.getByLabel('密码',{exact:true}).fill('123456')
  await page.getByRole('button',{name:'登录',exact:true}).click()
  await expect(page.getByTitle('对话')).toBeVisible()
  const runtime = await page.request.get(new URL('/api/runtime',page.url()).href)
  expect(await runtime.json()).toEqual({mode:'demo'})
}
