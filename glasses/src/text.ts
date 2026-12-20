import { measureTextWrap, pxTruncate, getTextWidth } from '@evenrealities/pretext'

/** The G2 draws every line 27 px tall, in one font at one size. */
export const LINE = 27
export const WIDTH = 576
export const HEIGHT = 288

/** Characters the G2 font draws reliably, beyond letters, digits and punctuation (Even's design guidelines). */
const GLYPHS = new Set([...'━─█▇▆▅▄▃▂▁▲△▶▷▼▽◀◁●○■□★☆╭╮╯╰│'])

/**
 * Makes text safe for the lens: no emoji or symbols the firmware would drop, no stray whitespace.
 * Letters in any script stay, since the font covers Latin, Cyrillic, Greek and CJK.
 */
export function clean(text: string): string {
  let out = ''
  for (const ch of text.replace(/\r/g, '')) {
    const cp = ch.codePointAt(0) ?? 0
    if (ch === '\n' || (cp >= 0x20 && cp < 0x7f) || GLYPHS.has(ch) || /\p{L}|\p{N}/u.test(ch) || /[\u00a0-\u024f\u2018-\u201f\u2026°]/.test(ch)) {
      out += ch
    } else if (/\s/u.test(ch)) {
      out += ' '
    }
  }
  return out.replace(/[ \t]+/g, ' ').replace(/ *\n */g, '\n').trim()
}

/** One line that fits in [px], cut with "..." if needed. */
export function fitLine(text: string, px: number): string {
  const one = clean(text).replace(/\n+/g, ' ')
  return pxTruncate(one, px)
}

/**
 * Wraps [text] to [px] wide and keeps at most [lines] lines, ending with "..." when cut.
 * Returns plain text with newlines, ready for a text container.
 */
export function fitBlock(text: string, px: number, lines: number): string {
  const words = clean(text).split(/\n/)
  const out: string[] = []
  for (const para of words) {
    let line = ''
    for (const word of para.split(' ')) {
      const next = line ? `${line} ${word}` : word
      if (getTextWidth(next) <= px) {
        line = next
        continue
      }
      if (line) out.push(line)
      line = getTextWidth(word) <= px ? word : pxTruncate(word, px)
    }
    out.push(line)
  }
  if (out.length <= lines) return out.join('\n')
  const kept = out.slice(0, lines)
  kept[lines - 1] = pxTruncate(`${kept[lines - 1]} ${out[lines]}`, px - 1)
  if (!kept[lines - 1].endsWith('...')) kept[lines - 1] = pxTruncate(`${kept[lines - 1]}...`, px)
  return kept.join('\n')
}

/** How many lines [text] takes at [px] wide. */
export function linesOf(text: string, px: number): number {
  return measureTextWrap(text, px).lineCount
}

/** "2:30" or "14:30", following the phone's own clock style. */
export function clock(t: number, hour12 = usesTwelveHour()): string {
  const d = new Date(t)
  const h = d.getHours()
  const m = String(d.getMinutes()).padStart(2, '0')
  if (!hour12) return `${String(h).padStart(2, '0')}:${m}`
  return `${h % 12 === 0 ? 12 : h % 12}:${m}`
}

export function usesTwelveHour(): boolean {
  try {
    return new Intl.DateTimeFormat(undefined, { hour: 'numeric' }).resolvedOptions().hour12 !== false
  } catch {
    return true
  }
}

const DAYS = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat']
const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec']

/** "Mon, Dec 21" */
export function day(t: number): string {
  const d = new Date(t)
  return `${DAYS[d.getDay()]}, ${MONTHS[d.getMonth()]} ${d.getDate()}`
}

/** "5m ago", "2h ago" */
export function ago(now: number, t: number): string {
  const mins = Math.max(0, Math.round((now - t) / 60_000))
  if (mins < 1) return 'now'
  if (mins < 60) return `${mins}m ago`
  return `${Math.floor(mins / 60)}h ago`
}
