import type { HudItem, HudState, Action } from './types'
import { ago, clock, day, fitBlock, fitLine } from './text'

/** One text box on the lens. Brightness 0 (dimmest) to 4 (brightest) is the only way to show importance. */
export interface TextBox {
  name: string
  x: number
  y: number
  w: number
  h: number
  content: string
  level: 0 | 1 | 2 | 3 | 4
  border?: { width: number; color: number; radius: number }
  padding?: number
  capture?: boolean
}

/** A native G2 list: the glasses move the highlight themselves as you swipe. */
export interface ListBox {
  name: string
  x: number
  y: number
  w: number
  h: number
  items: string[]
}

export interface Page {
  kind: 'home' | 'detail' | 'held' | 'tune' | 'notice'
  texts: TextBox[]
  /** When present, the list gets your taps and swipes; otherwise the text box marked capture does. */
  list?: ListBox
}

/** What each row of a list means, in the same order as its items. */
export type Row =
  | { type: 'item'; id: string }
  | { type: 'held' }
  | { type: 'mode' }
  | { type: 'none' }
  | { type: 'action'; action: Action | 'back' }

export const LIST_ITEM_MAX = 64
const ROW_PX = 520
const HINT = 0

function rowText(item: HudItem): string {
  const lead = item.pinned ? '★ ' : '● '
  const who = item.who && item.who !== item.app ? item.who : item.app
  const body = item.text || item.title
  return fitLine(`${lead}${who}: ${body}`, ROW_PX).slice(0, LIST_ITEM_MAX)
}

export function homePage(s: HudState, now: number): { page: Page; rows: Row[] } {
  const rows: Row[] = []
  const items: string[] = []
  for (const it of s.top) {
    items.push(rowText(it))
    rows.push({ type: 'item', id: it.id })
  }
  if (s.top.length === 0) {
    items.push('Nothing needs you right now')
    rows.push({ type: 'none' })
  }
  if (s.heldCount > 0) {
    items.push(`${s.heldCount} held for later`)
    rows.push({ type: 'held' })
  }
  items.push(`Mode: ${s.modeLabel}${s.manual ? '' : ' (auto)'}. Tap to change`)
  rows.push({ type: 'mode' })

  let next: string
  if (s.next && s.inMeeting && s.next.begin <= now) {
    next = `${fitLine(`Now: ${s.next.title}`, 520)}\nUntil ${clock(s.next.end)}`
  } else if (s.next) {
    const where = s.next.location ? `, ${s.next.location}` : ''
    next = `${fitLine(`Next: ${s.next.title} at ${clock(s.next.begin)}`, 520)}\n${fitLine(`${s.next.until}${where}`, 520)}`
  } else {
    next = 'Nothing else on your calendar today'
  }

  const page: Page = {
    kind: 'home',
    texts: [
      { name: 'time', x: 16, y: 6, w: 330, h: 32, level: 4, padding: 2, content: `${clock(now)}   ${day(now)}` },
      { name: 'mode', x: 360, y: 6, w: 204, h: 32, level: 2, padding: 2, content: fitLine(s.modeLabel + (s.manual ? '' : ' mode'), 196) },
      { name: 'next', x: 12, y: 42, w: 552, h: 70, level: 4, padding: 6, border: { width: 2, color: 9, radius: 6 }, content: next },
      { name: 'label', x: 16, y: 114, w: 300, h: 28, level: 1, padding: 0, content: 'For you now' },
      { name: 'hint', x: 16, y: 260, w: 544, h: 28, level: HINT, padding: 0, content: 'tap open / hold tune / double-tap exit' },
    ],
    list: { name: 'home', x: 8, y: 140, w: 560, h: 120, items },
  }
  return { page, rows }
}

/** One item read in full. A pop-up uses the same page, arriving by itself. */
export function detailPage(item: HudItem, now: number): Page {
  const who = item.who && item.who !== item.app ? `${item.who} (${item.app})` : item.app
  const body = item.title && item.title !== item.who ? `${item.title}\n${item.text}` : item.text
  return {
    kind: 'detail',
    texts: [
      { name: 'who', x: 16, y: 6, w: 544, h: 32, level: 4, padding: 2, content: fitLine(`● ${who}, ${ago(now, item.time)}`, 536) },
      { name: 'body', x: 16, y: 40, w: 544, h: 172, level: 3, padding: 4, capture: true, content: fitBlock(body, 532, 6) },
      { name: 'why', x: 16, y: 216, w: 544, h: 32, level: 1, padding: 2, content: fitLine(item.reason, 536) },
      { name: 'hint', x: 16, y: 256, w: 544, h: 30, level: HINT, padding: 2, content: 'tap got it / double-tap hold / hold tune' },
    ],
  }
}

export function heldPage(items: HudItem[], afterBreak: boolean): { page: Page; rows: Row[] } {
  const rows: Row[] = items.map((it) => ({ type: 'item', id: it.id }))
  const list = items.map(rowText).map((t) => t.replace(/^● /, ''))
  if (list.length === 0) {
    list.push('Nothing held right now')
    rows.push({ type: 'none' })
  }
  const title = afterBreak ? `Held while you were busy (${items.length})` : `Held for later (${items.length})`
  return {
    rows,
    page: {
      kind: 'held',
      texts: [
        { name: 'title', x: 16, y: 6, w: 544, h: 32, level: 3, padding: 2, content: title },
        { name: 'hint', x: 16, y: 258, w: 544, h: 28, level: HINT, padding: 0, content: 'tap open / hold tune / double-tap back' },
      ],
      // Native list rows are 40 px; size the list to its rows so they start at the top.
      list: { name: 'held', x: 8, y: 40, w: 560, h: Math.min(214, list.length * 40 + 8), items: list },
    },
  }
}

export const TUNE_OPTIONS: { label: string; action: Action | 'back' }[] = [
  { label: 'Show more like this', action: 'more' },
  { label: 'Show less like this', action: 'less' },
  { label: 'Always let through', action: 'always' },
  { label: 'Can wait for a break', action: 'wait' },
  { label: 'Only after 6 PM', action: 'after6' },
  { label: 'Never while driving', action: 'notdriving' },
  { label: 'Pin to home', action: 'pin' },
  { label: 'Never show on the glasses', action: 'never' },
  { label: 'Back', action: 'back' },
]

export function tunePage(item: HudItem): { page: Page; rows: Row[] } {
  const who = item.who && item.who !== item.app ? item.who : item.app
  return {
    rows: TUNE_OPTIONS.map((o) => ({ type: 'action', action: o.action })),
    page: {
      kind: 'tune',
      texts: [
        { name: 'title', x: 16, y: 6, w: 544, h: 32, level: 3, padding: 2, content: fitLine(`Tune: ${who}`, 536) },
        { name: 'why', x: 16, y: 226, w: 544, h: 30, level: 1, padding: 2, content: fitLine(item.reason, 536) },
        { name: 'hint', x: 16, y: 258, w: 544, h: 28, level: HINT, padding: 0, content: 'tap choose / double-tap back' },
      ],
      list: { name: 'tune', x: 8, y: 40, w: 400, h: 184, items: TUNE_OPTIONS.map((o) => o.label) },
    },
  }
}

/** A message with no list: pairing, or the phone app being out of reach. */
export function noticePage(title: string, body: string, hint = 'double-tap exit'): Page {
  return {
    kind: 'notice',
    texts: [
      { name: 'title', x: 16, y: 6, w: 544, h: 32, level: 4, padding: 2, content: fitLine(title, 536) },
      { name: 'body', x: 16, y: 44, w: 544, h: 200, level: 3, padding: 4, capture: true, content: fitBlock(body, 532, 7) },
      { name: 'hint', x: 16, y: 256, w: 544, h: 30, level: HINT, padding: 2, content: hint },
    ],
  }
}

/** The plain objects the Even Hub SDK takes for a page. Container IDs follow the order of the boxes. */
export function toContainers(page: Page) {
  const hasList = !!page.list
  const textObject = page.texts.map((t, i) => ({
    xPosition: t.x,
    yPosition: t.y,
    width: t.w,
    height: t.h,
    containerID: i + 1,
    containerName: t.name,
    content: t.content,
    textColor: t.level,
    paddingLength: t.padding ?? 4,
    borderWidth: t.border?.width ?? 0,
    borderColor: t.border?.color ?? 0,
    borderRadius: t.border?.radius ?? 0,
    isEventCapture: !hasList && t.capture ? 1 : 0,
  }))
  const listObject = page.list
    ? [{
        xPosition: page.list.x,
        yPosition: page.list.y,
        width: page.list.w,
        height: page.list.h,
        containerID: page.texts.length + 1,
        containerName: page.list.name,
        isEventCapture: 1,
        itemContainer: { itemCount: page.list.items.length, itemName: page.list.items, isItemSelectBorderEn: 1 },
      }]
    : []
  return {
    containerTotalNum: textObject.length + listObject.length,
    textObject,
    ...(listObject.length ? { listObject } : {}),
  }
}

/** The container ID of a named text box, for quick updates without rebuilding the page. */
export function idOf(page: Page, name: string): number {
  return page.texts.findIndex((t) => t.name === name) + 1
}
