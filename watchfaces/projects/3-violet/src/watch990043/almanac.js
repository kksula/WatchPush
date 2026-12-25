// 農曆與手機天氣同步的日出日落

// 2025 到 2060 年：[春節的國曆月日, 閏幾月, 每月大小（1=30天 0=29天）]
const FIRST_YEAR = 2025
const LUNAR = [
  [129, 6, '1010010101110'],
  [217, 0, '101001001110'],
  [206, 0, '110100100110'],
  [126, 5, '1110100100110'],
  [213, 0, '110101010011'],
  [203, 0, '010110101010'],
  [123, 3, '0110101101010'],
  [211, 0, '100101101101'],
  [131, 11, '0100101011101'],
  [219, 0, '010010101101'],
  [208, 0, '101001001101'],
  [128, 6, '1101001001011'],
  [215, 0, '110100100101'],
  [204, 0, '110101010010'],
  [124, 5, '1101101010100'],
  [212, 0, '101101011010'],
  [201, 0, '010101101101'],
  [122, 2, '0100101011011'],
  [210, 0, '010010011011'],
  [130, 7, '1010010010111'],
  [217, 0, '101001001011'],
  [206, 0, '101010100101'],
  [126, 5, '1011010100101'],
  [214, 0, '011011010010'],
  [202, 0, '101011011010'],
  [123, 3, '0101010110110'],
  [211, 0, '100100110111'],
  [201, 8, '0100100101111'],
  [219, 0, '010010010111'],
  [208, 0, '011001001011'],
  [128, 6, '0110101001010'],
  [215, 0, '111010100101'],
  [204, 0, '011010101010'],
  [124, 4, '1010101101100'],
  [212, 0, '101010101110'],
  [202, 0, '100100101110']
]
const DAY = 86400000
const MONTHS = ['', '正', '二', '三', '四', '五', '六', '七', '八', '九', '十', '十一', '十二']
const DIGITS = ['', '一', '二', '三', '四', '五', '六', '七', '八', '九', '十']

function dayNo(y, m, d) { return Math.round(Date.UTC(y, m - 1, d) / DAY) }

function fromNo(n) {
  const t = new Date(n * DAY)
  return { y: t.getUTCFullYear(), m: t.getUTCMonth() + 1, d: t.getUTCDate() }
}

function lunarOf(n) {
  let y = fromNo(n).y
  let row = LUNAR[y - FIRST_YEAR]
  if (row && n < dayNo(y, Math.floor(row[0] / 100), row[0] % 100)) {
    y--
    row = LUNAR[y - FIRST_YEAR]
  }
  if (!row) return null
  let rest = n - dayNo(y, Math.floor(row[0] / 100), row[0] % 100)
  for (let i = 0; i < row[2].length; i++) {
    const len = row[2].charAt(i) === '1' ? 30 : 29
    if (rest < len) {
      const leap = row[1] > 0 && i === row[1]
      const month = row[1] > 0 && i >= row[1] ? i : i + 1
      return { m: month, d: rest + 1, leap: leap }
    }
    rest -= len
  }
  return null
}

function dayName(d) {
  if (d <= 10) return '初' + DIGITS[d]
  if (d < 20) return '十' + DIGITS[d - 10]
  if (d === 20) return '二十'
  if (d < 30) return '廿' + DIGITS[d - 20]
  return '三十'
}

export function lunarText(y, m, d) {
  const l = lunarOf(dayNo(y, m, d))
  return l ? (l.leap ? '閏' : '') + MONTHS[l.m] + '月' + dayName(l.d) : ''
}

// The phone weather service supplies Unix timestamps. Only display values for
// the watch's current local date. No geographic defaults, network requests or
// positioning permissions are needed.
export function syncedSunTime(value, now) {
  if (typeof value !== 'number' && typeof value !== 'string') return '--:--'
  if (typeof value === 'string' && !/^\d{10}(?:\d{3})?$/.test(value)) return '--:--'
  const n = Number(value)
  if (!isFinite(n) || n <= 0 || Math.floor(n) !== n) return '--:--'
  const ms = n >= 1000000000000 ? n : n * 1000
  const t = new Date(ms)
  if (isNaN(t.getTime()) ||
      t.getFullYear() !== now.getFullYear() ||
      t.getMonth() !== now.getMonth() ||
      t.getDate() !== now.getDate()) return '--:--'
  const p2 = (v) => (v < 10 ? '0' + v : '' + v)
  return p2(t.getHours()) + ':' + p2(t.getMinutes())
}

// SUNSET_TIME was observed in the watch's weather-widget logs. The matching
// uppercase sunrise field and phone-side camelCase fields are candidates;
// actual cache mapping still requires device verification.
export function syncedSunTimes(weather, now) {
  if (!weather || typeof weather !== 'object') return ['--:--', '--:--']
  const get = (keys) => {
    for (let i = 0; i < keys.length; i++) {
      const value = syncedSunTime(weather[keys[i]], now)
      if (value !== '--:--') return value
    }
    return '--:--'
  }
  return [get(['SUNRISE_TIME', 'SUN_RISE_TIME', 'sunRise']),
          get(['SUNSET_TIME', 'SUN_SET_TIME', 'sunSet'])]
}
