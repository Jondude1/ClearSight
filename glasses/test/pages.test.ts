import { describe, expect, it } from 'vitest'
import { getTextWidth, measureTextWrap } from '@evenrealities/pretext'
import { detailPage, heldPage, homePage, noticePage, toContainers, tunePage, LIST_ITEM_MAX, type Page } from '../src/pages'
import { clean, fitBlock, fitLine, LINE, WIDTH, HEIGHT } from '../src/text'
import type { HudItem, HudState } from '../src/types'

const now = new Date(2026, 11, 21, 10, 48).getTime()

function item(over: Partial<HudItem> = {}): HudItem {
  return {
    id: 'a', app: 'Teams', who: 'Maria', title: 'Maria',
    text: 'Can you join the access control roadmap call at 3? Want your take on readers and the firmware gap.',
    reason: 'Shown: you open Maria (Teams) 8 of 9', time: now - 60_000, pinned: false, shown: true, ...over,
  }
}

function state(over: Partial<HudState> = {}): HudState {
  return {
    v: 1, now, mode: 'DESK', modeLabel: 'Desk', manual: false,
    next: { title: '1:1 with Maria', begin: now + 102 * 60_000, end: now + 132 * 60_000, location: 'Room B', until: 'in 1h 42m' },
    inMeeting: false,
    top: [item(), item({ id: 'b', app: 'Home Assistant', who: '', title: 'Garage', text: 'Garage door open since 9:15', pinned: true }), item({ id: 'c', app: 'Discord', who: 'printers', text: 'Kobra S1 print 82%' })],
    heldCount: 6, latest: null, breakAt: 0, appVersion: '1.0.1', ...over,
  }
}

/** The G2's real limits, from Even's display docs. */
function checkLimits(page: Page) {
  const c = toContainers(page)
  expect(c.containerTotalNum).toBeLessThanOrEqual(12)
  expect(c.textObject.length + (c.listObject?.length ?? 0)).toBeLessThanOrEqual(8)
  const capture = [...c.textObject, ...(c.listObject ?? [])].filter((x) => x.isEventCapture === 1)
  expect(capture).toHaveLength(1)
  const ids = new Set([...c.textObject, ...(c.listObject ?? [])].map((x) => x.containerID))
  expect(ids.size).toBe(c.containerTotalNum)
  for (const t of c.textObject) {
    expect(t.xPosition + t.width).toBeLessThanOrEqual(WIDTH)
    expect(t.yPosition + t.height).toBeLessThanOrEqual(HEIGHT)
    expect(t.content.length).toBeLessThanOrEqual(1000)
    expect(t.textColor).toBeGreaterThanOrEqual(0)
    expect(t.textColor).toBeLessThanOrEqual(4)
    // Every text box must show all its lines without scrolling.
    const inner = t.width - 2 * (t.paddingLength + t.borderWidth)
    const lines = measureTextWrap(t.content, inner).lineCount
    expect(lines * LINE, `${t.containerName}: "${t.content}"`).toBeLessThanOrEqual(t.height - 2 * t.borderWidth)
  }
  for (const l of c.listObject ?? []) {
    expect(l.xPosition + l.width).toBeLessThanOrEqual(WIDTH)
    expect(l.yPosition + l.height).toBeLessThanOrEqual(HEIGHT)
    expect(l.itemContainer.itemName.length).toBeGreaterThan(0)
    expect(l.itemContainer.itemName.length).toBeLessThanOrEqual(20)
    for (const name of l.itemContainer.itemName) {
      expect(name.length).toBeLessThanOrEqual(LIST_ITEM_MAX)
      expect(getTextWidth(name)).toBeLessThanOrEqual(l.width - 16)
    }
  }
}

describe('pages fit the G2 lens', () => {
  it('home', () => {
    const { page, rows } = homePage(state(), now)
    checkLimits(page)
    expect(rows.map((r) => r.type)).toEqual(['item', 'item', 'item', 'held', 'mode'])
    expect(page.texts.find((t) => t.name === 'next')!.content).toContain('Next: 1:1 with Maria at')
    expect(page.list!.items[1]).toMatch(/^★ Home Assistant: Garage door open/)
  })

  it('home with nothing to show, in a meeting', () => {
    const s = state({ top: [], heldCount: 0, inMeeting: true, next: { title: 'Roadmap call', begin: now - 5 * 60_000, end: now + 55 * 60_000, location: '', until: 'now' } })
    const { page, rows } = homePage(s, now)
    checkLimits(page)
    expect(rows.map((r) => r.type)).toEqual(['none', 'mode'])
    expect(page.texts.find((t) => t.name === 'next')!.content).toMatch(/^Now: Roadmap call\nUntil /)
  })

  it('detail with a very long message', () => {
    const long = item({ text: 'word '.repeat(400) })
    checkLimits(detailPage(long, now))
  })

  it('held list, full and empty', () => {
    const many = Array.from({ length: 20 }, (_, i) => item({ id: `h${i}`, app: 'LinkedIn', who: '', text: `Job alert number ${i} with a long description that goes on` }))
    checkLimits(heldPage(many, true).page)
    expect(heldPage(many, true).page.texts[0].content).toBe('Held while you were busy (20)')
    const empty = heldPage([], false)
    checkLimits(empty.page)
    expect(empty.rows[0].type).toBe('none')
  })

  it('tune and notice', () => {
    checkLimits(tunePage(item()).page)
    checkLimits(noticePage('Allow on your phone', 'Your phone is asking whether these glasses may connect to ClearSight. Tap Allow there to finish.'))
  })
})

describe('text helpers', () => {
  it('drops characters the G2 font cannot draw', () => {
    expect(clean('Dinner 🍝 at 7 ★')).toBe('Dinner at 7 ★')
    expect(clean('Café  déjà\tvu')).toBe('Café déjà vu')
  })

  it('cuts lines and blocks to fit', () => {
    const line = fitLine('x'.repeat(300), 200)
    expect(getTextWidth(line)).toBeLessThanOrEqual(200)
    expect(line.endsWith('...')).toBe(true)
    const block = fitBlock('word '.repeat(200), 300, 3)
    expect(block.split('\n')).toHaveLength(3)
    expect(block.endsWith('...')).toBe(true)
  })
})
