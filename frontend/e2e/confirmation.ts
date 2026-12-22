import { expect, type Page } from '@playwright/test'

export async function choose(page:Page, name:string) {
  const dialog = page.getByRole('alertdialog')
  await dialog.getByRole('button',{name,exact:true}).click()
  await expect(dialog).toHaveCount(0)
}
