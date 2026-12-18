// Keep the school calendar consistent with the API and the WeChat client.
export const learningTimeZone = 'Asia/Shanghai'

const dayFormatter = new Intl.DateTimeFormat('sv-SE', { timeZone: learningTimeZone })

export function learningDate(date = new Date()) {
  return dayFormatter.format(date)
}
