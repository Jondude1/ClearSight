import {
  OsEventTypeList,
  StartUpPageCreateResult,
  waitForEvenAppBridge,
  type EvenAppBridge,
} from '@evenrealities/even_hub_sdk'
import { Controller, type Display } from './app'
import { toInput } from './input'
import { Link, type Storage } from './link'
import { idOf, toContainers, type Page } from './pages'

function status(text: string) {
  const el = document.getElementById('status')
  if (el) el.textContent = text
}

/** Draws pages with the Even Hub bridge: the first page is a startup page, every later one a rebuild. */
class LensDisplay implements Display {
  private started = false
  constructor(private bridge: EvenAppBridge) {}

  async show(page: Page) {
    const containers = toContainers(page)
    if (!this.started) {
      const r = await this.bridge.createStartUpPageContainer(containers as never)
      if (r === StartUpPageCreateResult.success) {
        this.started = true
        return
      }
    }
    await this.bridge.rebuildPageContainer(containers as never)
    this.started = true
  }

  async update(page: Page, box: string, content: string) {
    await this.bridge.textContainerUpgrade({ containerID: idOf(page, box), containerName: box, content } as never)
  }

  async exit() {
    // Mode 1 asks the glasses to show their own exit dialog, as Even's review guidelines require.
    await this.bridge.shutDownPageContainer(1)
  }
}

async function boot() {
  status('Waiting for the Even app...')
  const bridge = await waitForEvenAppBridge()
  const storage: Storage = {
    get: (k) => bridge.getLocalStorage(k).then((v) => v ?? ''),
    set: async (k, v) => {
      await bridge.setLocalStorage(k, v)
    },
  }
  const controller = new Controller(new Link(storage), new LensDisplay(bridge), storage)
  bridge.onEvenHubEvent((event) => {
    if (event.sysEvent?.eventType === OsEventTypeList.FOREGROUND_ENTER_EVENT) {
      void controller.tick()
      return
    }
    const input = toInput(event)
    if (input) void controller.handle(input)
  })
  status('ClearSight is running on your glasses.')
  await controller.start()
}

boot().catch((e) => status(`ClearSight couldn't start: ${String(e)}`))
