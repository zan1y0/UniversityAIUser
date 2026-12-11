/** 本地时区的 YYYY-MM-DD：学习进度、打卡和计划都按当地日期归档，避免跨时区错位。 */
export function localDate(date = new Date()): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
}
