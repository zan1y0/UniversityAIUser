/** 中国标准时间（Asia/Shanghai）的 YYYY-MM-DD：打卡、计划和进度均以服务端同一时区归档，避免跨时区错位。 */
export function localDate(date = new Date()): string {
  const parts = new Intl.DateTimeFormat('en-US', {
    timeZone: 'Asia/Shanghai',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).formatToParts(date);
  const value = (type: string) => parts.find((part) => part.type === type)?.value ?? '';
  return `${value('year')}-${value('month')}-${value('day')}`;
}
