import { expect, it } from 'vitest'
import { learningDate } from '@/utils/learning-date'

it('复习日和周报按北京时间跨日，与浏览器所在时区无关', () => {
  expect(learningDate(new Date('2026-12-20T15:59:59Z'))).toBe('2026-12-20')
  expect(learningDate(new Date('2026-12-20T16:00:00Z'))).toBe('2026-12-21')
})
