import { describe, expect, it } from 'vitest'
import { Controller, type Display } from '../src/app'
import { Link, type Storage } from '../src/link'
import type { Page } from '../src/pages'
import type { HudItem, HudState } from '../src/types'

const now = new Date(2026, 11, 21, 10, 48).getTime()

function memory(init: Record<string, string> = {}): Storage {
  const m = { ...init }
  return { get: async (k) => m[k] ?? '', set: async (k, v) => void (m[k] = v) }
}

class FakeDisplay implements Display {
  pages: Page[] = []
  exited = false
  async show(page: Page) {
    this.pages.push(structuredClone(page))
  }
  async update() {}
  async exit() {
    this.exited = true
  }
  get last() {
    return this.pages[this.pages.length - 1]
  }
}

const maria: HudItem = {
  id: 'm1', app: 'Teams', who: 'Maria', title: 'Maria', text: 'Roadmap call at 3?', reason: 'Shown: a message to you',
  time: now - 10_000, pinned: false, shown: true,
}

/** A pretend phone app: answers like LinkServer and records what the glasses sent back. */
function phone(s: Partial<HudState> = {}) {
  const sent: { path: string; body?: string }[] = []
  const state: HudState = {
    v: 1, now, mode: 'DESK', modeLabel: 'Desk', manual: false, next: null, inMeeting: false,
    top: [maria], heldCount: 0, latest: null, breakAt: 0, appVersion: 'test', ...s,
  }
  const fetcher = (async (url: string, init?: RequestInit) => {
    const path = url.replace('http://127.0.0.1:8738', '')
    sent.push({ path, body: init?.body as string | undefined })
    const ok = (body: unknown) => new Response(JSON.stringify(body), { status: 200 })
    if (path === '/api/health') return ok({ ok: true })
    if (path === '/api/pair' && init?.method === 'POST') return ok({ id: 'p1' })
    if (path.startsWith('/api/pair?')) return ok({ status: 'approved', token: 't'.repeat(48) })
    if ((init?.headers as Record<string, string>)['x-clearsight-token'] !== 't'.repeat(48)) return new Response('{}', { status: 401 })
    if (path === '/api/state') return ok(state)
    if (path === '/api/held') return ok([{ ...maria, id: 'h1', shown: false }])
    if (path.startsWith('/api/item/')) return ok(maria)
    return ok({ ok: true })
  }) as unknown as typeof fetch
  return { sent, state, fetcher }
}

async function started(s: Partial<HudState> = {}, token = 't'.repeat(48)) {
  const p = phone(s)
  const storage = memory({ clearsight_token: token })
  const display = new FakeDisplay()
  const c = new Controller(new Link(storage, undefined, p.fetcher), display, storage, () => now)
  await c.start()
  c.stop()
  return { c, display, p }
}

describe('glasses controller', () => {
  it('shows the home screen with your top item', async () => {
    const { display } = await started()
    expect(display.last.kind).toBe('home')
    expect(display.last.list!.items[0]).toContain('Maria: Roadmap call at 3?')
  })

  it('pops up something new, and a tap counts as opened', async () => {
    const { c, display, p } = await started({ latest: maria })
    expect(display.last.kind).toBe('detail')
    await c.handle({ kind: 'click' })
    const fb = p.sent.find((x) => x.path === '/api/feedback')
    expect(JSON.parse(fb!.body!)).toEqual({ id: 'm1', action: 'open' })
    expect(display.last.kind).toBe('home')
  })

  it('a double tap on a pop-up holds it', async () => {
    const { c, p } = await started({ latest: maria })
    await c.handle({ kind: 'double' })
    expect(JSON.parse(p.sent.find((x) => x.path === '/api/feedback')!.body!).action).toBe('hold')
  })

  it('a long press opens tune, and a choice is sent', async () => {
    const { c, display, p } = await started()
    await c.handle({ kind: 'long', index: 0 })
    expect(display.last.kind).toBe('tune')
    await c.handle({ kind: 'click', index: 2 })
    expect(JSON.parse(p.sent.find((x) => x.path === '/api/feedback')!.body!)).toEqual({ id: 'm1', action: 'always' })
  }, 10_000)

  it('after a meeting ends it offers what was held', async () => {
    const { display } = await started({ breakAt: now - 1000, heldCount: 1 })
    expect(display.last.kind).toBe('held')
    expect(display.last.texts[0].content).toBe('Held while you were busy (1)')
  })

  it('pairs when there is no token yet', async () => {
    const p = phone()
    const storage = memory()
    const display = new FakeDisplay()
    const link = new Link(storage, undefined, p.fetcher)
    await link.load()
    expect(link.paired).toBe(false)
    expect(await link.pair(async () => undefined)).toBe(true)
    expect(await storage.get('clearsight_token')).toHaveLength(48)
    const c = new Controller(link, display, storage, () => now)
    await c.tick()
    expect(display.last.kind).toBe('home')
  })

  it('double tap on home asks the glasses to exit', async () => {
    const { c, display } = await started()
    await c.handle({ kind: 'double' })
    expect(display.exited).toBe(true)
  })
})
