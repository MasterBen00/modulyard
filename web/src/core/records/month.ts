/** Whole weeks, Monday first, that cover a month given as year-month. */
export function monthDays(month: string): string[] {
  const day = new Date(`${month}-01T00:00:00Z`)
  day.setUTCDate(day.getUTCDate() - ((day.getUTCDay() + 6) % 7))
  const days: string[] = []
  do {
    for (let i = 0; i < 7; i++) {
      days.push(day.toISOString().slice(0, 10))
      day.setUTCDate(day.getUTCDate() + 1)
    }
  } while (day.toISOString().slice(0, 7) <= month)
  return days
}
