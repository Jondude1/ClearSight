// A stand-in for the ClearSight phone app, for trying the glasses app in Even's simulator.
// It answers on 127.0.0.1:8738 like LinkServer.kt: serves dist/, approves pairing after a moment,
// and prints every reaction the glasses send back.
//
//   npm run build && node tools/mock-phone.mjs
//   evenhub-simulator http://127.0.0.1:8738/

import { createServer } from 'node:http'
import { readFile } from 'node:fs/promises'
import { extname, join, normalize } from 'node:path'

const root = join(import.meta.dirname, '..', 'dist')
const token = 'f'.repeat(48)
const now = () => Date.now()
const min = 60_000

const items = [
  { id: 'm1', app: 'Teams', who: 'Maria', title: 'Maria', text: 'Can you join the access control roadmap call at 3? Want your take on readers.', reason: 'Shown: you open Maria (Teams) 8 of 9', time: now() - 4 * min, pinned: false, shown: true },
  { id: 'g1', app: 'Home Assistant', who: '', title: 'Garage', text: 'Garage door open since 9:15', reason: 'Shown: you pinned it', time: now() - 30 * min, pinned: true, shown: true },
  { id: 'k1', app: 'Discord', who: 'printers', title: 'printers', text: 'Kobra S1 print 82%, 41 minutes left', reason: 'Shown: you open printers (Discord) 5 of 6', time: now() - 12 * min, pinned: false, shown: true },
]
const held = [
  { id: 'h1', app: 'Amazon', who: '', title: 'Amazon', text: 'Your package arrives Tuesday', reason: 'Held: you skip Amazon 14 of 15', time: now() - 50 * min, pinned: false, shown: false },
  { id: 'h2', app: 'LinkedIn', who: '', title: 'LinkedIn', text: '3 new job alerts for you', reason: 'Held: you skip LinkedIn 9 of 10', time: now() - 70 * min, pinned: false, shown: false },
]
let mode = 0
const modes = [['DESK', 'Desk', false], ['BENCH', 'Workbench', true], ['DRIVE', 'Driving', true], ['HOME', 'Home', true]]
let latest = process.argv.includes('--popup') ? { ...items[0], id: 'pop1', time: now() } : null

function state() {
  const [m, label, manual] = modes[mode]
  return {
    v: 1, now: now(), mode: m, modeLabel: label, manual,
    next: { title: '1:1 with Maria', begin: now() + 102 * min, end: now() + 132 * min, location: 'Room B', until: 'in 1h 42m' },
    inMeeting: false, top: items, heldCount: held.length, latest, breakAt: 0, appVersion: 'mock',
  }
}

const types = { '.html': 'text/html', '.js': 'text/javascript', '.png': 'image/png', '.css': 'text/css' }
const cors = {
  'access-control-allow-origin': '*',
  'access-control-allow-headers': 'content-type, x-clearsight-token',
  'access-control-allow-methods': 'GET, POST, OPTIONS',
  'access-control-allow-private-network': 'true',
}

createServer(async (req, res) => {
  const url = new URL(req.url, 'http://127.0.0.1')
  const json = (body, code = 200) => { res.writeHead(code, { ...cors, 'content-type': 'application/json' }); res.end(JSON.stringify(body)) }
  if (req.method === 'OPTIONS') { res.writeHead(204, cors); return res.end() }
  let body = ''
  for await (const chunk of req) body += chunk
  const p = url.pathname
  if (!p.startsWith('/api/')) {
    const file = normalize(join(root, p === '/' ? 'index.html' : p))
    if (!file.startsWith(root)) { res.writeHead(400); return res.end() }
    try { res.writeHead(200, { 'content-type': types[extname(file)] ?? 'application/octet-stream' }); return res.end(await readFile(file)) }
    catch { res.writeHead(404); return res.end() }
  }
  if (p === '/api/health') return json({ ok: true, app: 'clearsight', version: 'mock' })
  if (p === '/api/pair' && req.method === 'POST') { console.log('pair requested: approving'); return json({ id: 'p1' }) }
  if (p === '/api/pair') return json({ status: 'approved', token })
  if (req.headers['x-clearsight-token'] !== token) return json({ error: 'pair' }, 401)
  if (p === '/api/state') return json(state())
  if (p === '/api/held') return json(held)
  if (p.startsWith('/api/item/')) { const id = p.slice(10); return json([...items, ...held, latest].find((x) => x?.id === id) ?? items[0]) }
  if (p === '/api/feedback') { console.log('feedback', body); if (latest && JSON.parse(body).id === latest.id) latest = null; return json({ ok: true }) }
  if (p === '/api/mode') { mode = (mode + 1) % modes.length; console.log('mode ->', modes[mode][1]); return json(state()) }
  json({ error: 'not found' }, 404)
}).listen(8738, '127.0.0.1', () => console.log('mock phone on http://127.0.0.1:8738'))
