import { expect, test } from '@playwright/test'
import { mkdirSync } from 'node:fs'
import { resolve } from 'node:path'

test('personal resources: saved knowledge, original first, exhausted pool, explicit repetition', async ({ page, request }, testInfo) => {
  const base = '/api'
  const login = await request.post(`${base}/auth/login`, { data: { username: 'student', password: '123456' } })
  const auth = (await login.json()).data
  const headers = { Authorization: `Bearer ${auth.token}` }
  const create = await request.post(`${base}/question`, { headers, data: { subjectId: 1, stem: '求函数 y=x² 在区间 [0,2] 上的值域。', answer: '[0,4]', source: '自动化联调，Mock模型' } })
  const id = (await create.json()).data
  expect(Number(id)).toBeGreaterThan(0)
  try {
    await page.goto('/login')
    await page.getByLabel('用户名').fill('student'); await page.getByLabel('密码', { exact: true }).fill('123456')
    await page.getByRole('button', { name: '进入知错工作台' }).click(); await expect(page).toHaveURL(/\/$/)
    await page.goto(`/question/${id}`); await page.getByRole('tab', { name: '学习与练习' }).click()
    await expect(page.getByText('原题未练 · 已练变式 0 道')).toBeVisible()
    await page.getByRole('button', { name: '获取知识内容' }).click(); await expect(page.getByText('知识内容已生成并保存', { exact: true })).toBeVisible()
    await page.getByRole('button', { name: '再次查看知识内容' }).click(); await expect(page.getByText('已复用保存的知识内容', { exact: true })).toBeVisible()
    await page.getByRole('button', { name: '开始练习', exact: true }).click(); await expect(page.getByText('优先练习本人原题', { exact: true })).toBeVisible()
    await page.locator('.learning-resources').getByText('答对了', { exact: true }).click(); await page.getByRole('button', { name: '保存本次练习' }).click()
    await expect(page.getByText('本次练习已记录。继续练习将重新查询未练题。')).toBeVisible()
    await page.getByRole('button', { name: '继续练习', exact: true }).click(); await expect(page.getByText('新题已生成并保存', { exact: true })).toBeVisible()
    await expect(page.getByText('原题已练 · 已练变式 0 道')).toBeVisible()
    await expect(page.getByRole('tab', { name: 'AI 变式题 · 3' })).toBeVisible()
    const list = async () => (await (await request.get(`${base}/variant/list?questionId=${id}`, { headers })).json()).data
    const batch = await list(); expect(batch).toHaveLength(3)
    const reused = await request.post(`${base}/learning/practice/next/${id}`, { headers }); expect((await reused.json()).data.source).toBe('existing')
    for (const variant of batch) {
      const result = await request.post(`${base}/practice`, { headers, data: { variantId: variant.id, isCorrect: 0, userAnswer: '自动化自评：答错仍视为已练' } })
      expect((await result.json()).code).toBe(0)
    }
    await page.getByRole('button', { name: '继续练习', exact: true }).click(); await expect.poll(async () => (await list()).length).toBe(6)
    await page.locator('.learning-resources').getByText('答对了', { exact: true }).click(); await page.getByRole('button', { name: '保存本次练习' }).click()
    await expect(page.getByRole('button', { name: '重新练习本题' })).toBeVisible()
    await expect(page.getByText('原题已练 · 已练变式 4 道')).toBeVisible()
    const dir = resolve(process.env.THESIS_EVIDENCE_DIR || testInfo.outputDir)
    mkdirSync(dir, { recursive: true })
    await page.screenshot({ path: resolve(dir, 'learning-loop-mock.png'), fullPage: true })
    await page.getByRole('button', { name: '重新练习本题' }).click(); await page.locator('.learning-resources').getByText('仍然答错', { exact: true }).click(); await page.getByRole('button', { name: '保存本次练习' }).click()
    await expect(page.getByRole('button', { name: '重新练习本题' })).toBeVisible(); expect(await list()).toHaveLength(6)
    await expect(page.getByText('原题已练 · 已练变式 4 道')).toBeVisible()
  } finally { await request.delete(`${base}/question/${id}`, { headers }) }
})

test('editing only the source preserves a plain-text question, absent answer and learning resources', async ({ page, request }) => {
  const login = await request.post('/api/auth/login', { data: { username: 'student', password: '123456' } })
  const headers = { Authorization: `Bearer ${(await login.json()).data.token}` }
  const stem = '已知 0 < x < 3，求 x² 的取值范围。'
  const create = await request.post('/api/question', { headers, data: { subjectId: 1, stem } })
  const id = (await create.json()).data
  expect(id).toBeGreaterThan(0)
  try {
    const knowledge = async () => (await (await request.post(`/api/learning/knowledge/${id}`, { headers })).json()).data
    const initial = await knowledge()
    expect(initial.reused).toBe(false)
    await page.goto('/login')
    await page.getByLabel('用户名').fill('student')
    await page.getByLabel('密码', { exact: true }).fill('123456')
    await page.getByRole('button', { name: '进入知错工作台' }).click()
    await expect(page).toHaveURL(/\/$/)
    await page.goto(`/question/${id}`)
    await page.getByRole('button', { name: '编辑错题' }).click()
    const dialog = page.getByRole('dialog', { name: '编辑错题' })
    await dialog.getByLabel('来源').fill('作业订正')
    await dialog.getByRole('button', { name: '保存修改' }).click()
    await expect(dialog).toBeHidden()
    const detail = (await (await request.get(`/api/question/${id}`, { headers })).json()).data
    expect(detail.source).toBe('作业订正')
    expect(detail.stem).toBe(stem)
    expect(detail.answer == null).toBe(true)
    expect(await knowledge()).toMatchObject({ id: initial.id, reused: true })
  } finally {
    await request.delete(`/api/question/${id}`, { headers })
  }
})
