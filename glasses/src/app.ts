import { Link, NotPaired, Offline, type Storage } from './link'
import { detailPage, heldPage, homePage, noticePage, tunePage, type Page, type Row } from './pages'
import type { Action, HudItem, HudState } from './types'

/** Draws pages on the lens. The real one wraps the Even Hub bridge; tests use a fake. */
export interface Display {
  show(page: Page): Promise<void>
  update(page: Page, box: string, content: string): Promise<void>
  exit(): Promise<void>
}

export type Input = { kind: 'click' | 'double' | 'long'; index?: number }

const POLL_MS = 3000
const POPUP_MS = 20_000
const POPUP_FRESH_MS = 120_000

/**
 * Runs the glasses side: polls the phone, decides which page to show, and turns taps into feedback.
 * Every reaction is sent back so the phone app can learn from it.
 */
export class Controller {
  private page: Page | null = null
  private rows: Row[] = []
  private index = 0
  private item: HudItem | null = null
  private popupTimer: ReturnType<typeof setTimeout> | null = null
  private sig = ''
  private lastPopup = ''
  private lastBreak = 0
  private last: HudState | null = null
  private queue: Promise<void> = Promise.resolve()
  private timer: ReturnType<typeof setInterval> | null = null

  constructor(
    private link: Link,
    private display: Display,
    private storage: Storage,
    private now: () => number = () => Date.now(),
  ) {}

  /** Runs [job] after whatever is already running, so pages never draw over each other. */
  private run(job: () => Promise<void>) {
    this.queue = this.queue.then(job).catch(() => undefined)
    return this.queue
  }

  async start() {
    this.lastPopup = (await this.storage.get('clearsight_popup').catch(() => '')) || ''
    this.lastBreak = Number((await this.storage.get('clearsight_break').catch(() => '0')) || 0)
    await this.link.load()
    await this.run(() => this.tick())
    this.timer = setInterval(() => void this.run(() => this.tick()), POLL_MS)
  }

  stop() {
    if (this.timer) clearInterval(this.timer)
    this.clearPopup()
  }

  private async draw(page: Page, rows: Row[] = []) {
    this.page = page
    this.rows = rows
    this.index = 0
    this.sig = ''
    await this.display.show(page)
  }

  /** One poll: pairing first, then the home screen, a pop-up or the held list after a break. */
  async tick() {
    if (!this.link.paired) return this.pairFlow()
    let s: HudState
    try {
      s = await this.link.state()
    } catch (e) {
      if (e instanceof NotPaired) {
        await this.link.forget()
        return this.pairFlow()
      }
      if (e instanceof Offline && this.page?.kind !== 'notice') {
        await this.draw(noticePage('Phone app not reachable', 'Open ClearSight on your phone and check that Read notifications is on in its Setup tab. The glasses will reconnect by themselves.'))
      }
      return
    }
    this.last = s
    // Only the home screen gets interrupted; a page you opened stays until you leave it.
    if (this.page && this.page.kind !== 'home' && this.page.kind !== 'notice') return

    const now = this.now()
    if (s.latest && s.latest.id !== this.lastPopup && now - s.latest.time < POPUP_FRESH_MS) {
      this.lastPopup = s.latest.id
      await this.storage.set('clearsight_popup', s.latest.id)
      return this.openDetail(s.latest, true)
    }
    if (s.breakAt > this.lastBreak && s.heldCount > 0) {
      this.lastBreak = s.breakAt
      await this.storage.set('clearsight_break', String(s.breakAt))
      return this.openHeld(true)
    }
    await this.renderHome(s)
  }

  private async renderHome(s: HudState) {
    const now = this.now()
    const { page, rows } = homePage(s, now)
    const sig = JSON.stringify([page.list?.items, page.texts.filter((t) => t.name !== 'time').map((t) => t.content)])
    if (this.page?.kind === 'home' && sig === this.sig) {
      // Same content: just move the clock, which doesn't flicker.
      const time = page.texts.find((t) => t.name === 'time')!
      const was = this.page.texts.find((t) => t.name === 'time')!
      if (time.content !== was.content) {
        was.content = time.content
        await this.display.update(this.page, 'time', time.content)
      }
      return
    }
    const keep = this.page?.kind === 'home' ? this.index : 0
    await this.draw(page, rows)
    this.sig = sig
    this.index = Math.min(keep, rows.length - 1)
  }

  private async goHome() {
    this.clearPopup()
    this.page = null
    if (this.last) await this.renderHome(this.last)
    await this.tick()
  }

  private async pairFlow() {
    if (!(await this.link.healthy())) {
      if (this.page?.kind !== 'notice') {
        await this.draw(noticePage('Phone app not reachable', 'Install ClearSight on this phone and turn on Read notifications in its Setup tab. The glasses will connect by themselves.'))
      }
      return
    }
    await this.draw(noticePage('Allow on your phone', 'Your phone is asking whether these glasses may connect to ClearSight. Tap Allow there to finish.'))
    const ok = await this.link.pair().catch(() => false)
    if (!ok) {
      await this.draw(noticePage('Not connected', 'The phone said no, or nobody answered. Open ClearSight on the glasses again to retry.'))
      return
    }
    this.page = null
    await this.tick()
  }

  private clearPopup() {
    if (this.popupTimer) clearTimeout(this.popupTimer)
    this.popupTimer = null
  }

  private async openDetail(item: HudItem, popup: boolean) {
    this.clearPopup()
    this.item = item
    await this.draw(detailPage(item, this.now()))
    if (popup) {
      this.popupTimer = setTimeout(() => {
        void this.run(async () => {
          if (this.page?.kind !== 'detail' || this.item?.id !== item.id) return
          await this.link.feedback(item.id, 'ignore').catch(() => undefined)
          await this.goHome()
        })
      }, POPUP_MS)
    }
  }

  private async openHeld(afterBreak: boolean) {
    const items = await this.link.held().catch(() => [] as HudItem[])
    const { page, rows } = heldPage(items, afterBreak)
    this.heldItems = items
    await this.draw(page, rows)
  }

  private heldItems: HudItem[] = []

  private async openTune(item: HudItem) {
    this.clearPopup()
    this.item = item
    const { page, rows } = tunePage(item)
    await this.draw(page, rows)
  }

  private findItem(id: string): HudItem | undefined {
    return this.last?.top.find((x) => x.id === id) ?? this.heldItems.find((x) => x.id === id)
  }

  private async itemAt(row: Row | undefined): Promise<HudItem | null> {
    if (row?.type !== 'item') return null
    return this.link.item(row.id).catch(() => this.findItem(row.id) ?? null)
  }

  private async send(action: Action) {
    if (this.item) await this.link.feedback(this.item.id, action).catch(() => undefined)
  }

  /** A tap, double tap or long press from the temples or the R1 ring. */
  handle(input: Input) {
    if (typeof input.index === 'number' && input.index >= 0) this.index = input.index
    return this.run(() => this.react(input))
  }

  private async react(input: Input) {
    const page = this.page
    if (!page) return
    const row = this.rows[this.index]
    switch (page.kind) {
      case 'home':
        if (input.kind === 'double') return this.display.exit()
        if (input.kind === 'long') {
          const it = await this.itemAt(row)
          if (it) await this.openTune(it)
          return
        }
        if (row?.type === 'item') {
          const it = await this.itemAt(row)
          if (it) await this.openDetail(it, false)
        } else if (row?.type === 'held') {
          await this.openHeld(false)
        } else if (row?.type === 'mode') {
          const s = await this.link.cycleMode().catch(() => null)
          if (s) {
            this.last = s
            await this.renderHome(s)
          }
        }
        return
      case 'detail':
        if (input.kind === 'long') return this.openTune(this.item!)
        await this.send(input.kind === 'double' ? 'hold' : 'open')
        return this.goHome()
      case 'held':
        if (input.kind === 'double') return this.goHome()
        if (row?.type !== 'item') return
        {
          const it = await this.itemAt(row)
          if (!it) return
          if (input.kind === 'long') return this.openTune(it)
          return this.openDetail(it, false)
        }
      case 'tune': {
        if (input.kind === 'double' || row?.type !== 'action' || row.action === 'back') return this.goHome()
        if (input.kind !== 'click') return
        await this.send(row.action)
        await this.draw(noticePage('Got it', 'ClearSight will use that from now on. You can change it any time in the phone app, under What matters.', ''))
        await new Promise((r) => setTimeout(r, 1500))
        return this.goHome()
      }
      case 'notice':
        if (input.kind === 'double') return this.display.exit()
        if (this.link.paired) return this.goHome()
        return
    }
  }
}
