// 스토어의 스크린샷을 찍는다: 앱에 들어가는 게임(app/src/main/assets/imagematch.html)을 크롬으로 띄워 ../store/screenshots 에 넣는다.
//   ./sync_html.sh && node tools/make_store_shots.mjs [이름의 일부 …]     예: tablet, 03   (Node 22 이상과 크롬이 필요하다)
// 화면은 게임이 그린 그대로다. 스테이지와 점수, 남은 시간만 보기 좋게 정해 주고, 짝은 실제로 눌러 지운다.
// 사람의 사진과 이름이 있는 타일은 나오지 않게 한다(PRIVATE).
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.join(path.dirname(fileURLToPath(import.meta.url)), '..'), OUT = path.join(ROOT, '..', 'store', 'screenshots');
const GAME = fs.readFileSync(path.join(ROOT, 'app/src/main/assets/imagematch.html')), only = process.argv.slice(2);
const CHROME = [process.env.CHROME, 'C:/Program Files/Google/Chrome/Application/chrome.exe', 'C:/Program Files (x86)/Google/Chrome/Application/chrome.exe',
  '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome', '/usr/bin/google-chrome', '/usr/bin/chromium'].find(f => f && fs.existsSync(f));
if (!CHROME) throw new Error('크롬을 찾지 못했다. 환경 변수 CHROME 에 경로를 준다');
const sleep = ms => new Promise(r => setTimeout(r, ms));

// 휴대폰은 360×640 을 세 배로(1080×1920), 태블릿은 1280×720 을 두 배로(2560×1440). 플레이는 태블릿에 16:9 와 9:16 만 받는다.
const PHONE = [360, 640, 3], PHONE_WIDE = [640, 360, 3], TAB = [1280, 720, 2], TAB_TALL = [720, 1280, 2];

/** 오늘의 퍼즐은 이날의 것을 찍는다: 사람의 사진이나 이름이 없고 돌과 얼음이 함께 있는 날이다. */
const DAY = '2027-07-15';

/** 게임보다 먼저 돈다: 앱 안인 척하고, 날짜와 난수를 고정하고(언제 찍어도 같은 판), 누른 뒤의 정한 순간에 연출의 시계를 멈출 수 있게 한다. */
const before = (day) => {
  const Real = Date;
  window.Date = class extends Real { constructor(...a) { super(...(a.length ? a : [`${day}T12:00:00`])); } };
  window.ImageMatchApp = { postMessage() {} };
  let n = 20270101 + Number(location.search.slice(1));
  Math.random = () => { n = (n + 0x6D2B79F5) | 0; let t = Math.imul(n ^ (n >>> 15), 1 | n); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296; };
  const real = performance.now.bind(performance), raf = window.requestAnimationFrame.bind(window);
  let stopAt = Infinity;
  performance.now = () => Math.min(real(), stopAt);
  window.requestAnimationFrame = f => raf(() => f(performance.now()));
  window.stopAfterTap = ms => window.addEventListener('pointerdown', () => { stopAt = real() + ms; }, { capture: true, once: true });
};
const db = (mode, work) => `new Promise((ok, no) => { const q = indexedDB.open('ImageMatchDB', 1);
  q.onupgradeneeded = () => q.result.createObjectStore('gameState', { keyPath: 'id' }); q.onerror = () => no(q.error);
  q.onsuccess = () => { const tx = q.result.transaction('gameState', '${mode}'), s = tx.objectStore('gameState'); const r = ${work}; tx.oncomplete = () => { q.result.close(); ok(r?.result ?? null); }; }; })`;

/** 사람의 사진, 이름, 날짜가 있는 타일. 허락을 받아 게임에 넣은 것이지만 홍보 그림에는 내지 않고, 판에 없는 다른 그림으로 짝을 맞춰 바꾼다. */
const PRIVATE = new Set([2, 12, 15, 31, 36, 37, 38, 39, 42, 55, 63, 67]);
const hidePrivate = board => {
  const used = new Set(board.flat()), free = Array.from({ length: 35 }, (_, i) => 68 + i).filter(t => !used.has(t)), to = new Map();
  return board.map(r => r.map(t => { if (!PRIVATE.has(t)) return t; if (!to.has(t)) to.set(t, free.pop()); return to.get(t); }));
};

/** 지나온 스테이지의 별과, 어제까지 엿새를 이어 이긴 오늘의 퍼즐. */
const yesterday = new Date(Date.parse(DAY) - 864e5).toISOString().slice(0, 10);
const RECORDS = { stars: '0' + '3332333323332333333233323333233323332333323233322'.slice(0, 47), daily: { last: yesterday, stars: 3, streak: 6, best: 9, days: 21 } };

class Page {
  static async open(port, base, [w, h, scale]) {
    const p = new Page(), t = await (await fetch(`http://127.0.0.1:${port}/json/new?about:blank`, { method: 'PUT' })).json();
    Object.assign(p, { base, w, h, n: 0, wait: new Map(), errors: [], ws: new WebSocket(t.webSocketDebuggerUrl) });
    await new Promise((ok, no) => { p.ws.onopen = ok; p.ws.onerror = no; });
    p.ws.onmessage = e => {
      const m = JSON.parse(e.data), w = p.wait.get(m.id);
      if (w) { p.wait.delete(m.id); m.error ? w[1](new Error(m.error.message)) : w[0](m.result); }
      if (m.method === 'Runtime.exceptionThrown') p.errors.push(m.params.exceptionDetails.exception?.description ?? m.params.exceptionDetails.text);
    };
    await p.send('Runtime.enable'); await p.send('Page.enable');
    await p.send('Page.addScriptToEvaluateOnNewDocument', { source: `(${before})('${DAY}')` });
    await p.send('Emulation.setDeviceMetricsOverride', { width: w, height: h, deviceScaleFactor: scale, mobile: true });
    await p.send('Emulation.setTouchEmulationEnabled', { enabled: true });
    return p;
  }
  send(method, params = {}) { return new Promise((...w) => { this.wait.set(++this.n, w); this.ws.send(JSON.stringify({ id: this.n, method, params })); }); }
  async js(expression) {
    const r = await this.send('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true });
    if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description ?? r.exceptionDetails.text);
    return r.result.value;
  }
  async go(to) {
    await this.send('Page.navigate', { url: this.base + to }); await sleep(1500);
    if (to.startsWith('/game')) { await this.key('Escape'); await sleep(600); } // 켤 때의 로고를 넘긴다
  }
  async tap(x, y) { await this.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x, y }] }); await this.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] }); }
  async key(...codes) { for (const c of codes) { await this.js(`window.dispatchEvent(new KeyboardEvent('keydown', { code: '${c}' }))`); await sleep(120); } }
  /** 지금 판을 저장하게 하고 읽는다. */
  async saved() { await this.js(`window.dispatchEvent(new Event('pagehide'))`); await sleep(60); return this.js(db('readonly', `s.get('current')`)); }

  /** 첫 화면을 연다. who: 고른 캐릭터. */
  async start({ who = 'bohee', stage = 27, score = 48250, hint = 7, seed = 1 } = {}) {
    this.seed = seed;
    await this.go('/blank');
    await this.js(db('readwrite', `(s.clear(), s.put({ id: 'characters', value: { picked: '${who}', added: [] } }), s.put({ id: 'records', value: ${JSON.stringify(RECORDS)} }), null)`));
    await this.go(`/game?${seed}#legacy=132400,48,${stage},${score},${hint}`);
    await this.reopen(g => { g.board.board = hidePrivate(g.board.board); });
  }
  /** 저장된 판을 고쳐 다시 연다. */
  async reopen(edit) {
    const rec = await this.saved(); edit(rec.gameState);
    await this.go('/blank'); await this.js(db('readwrite', `(s.put(${JSON.stringify(rec)}), null)`)); await this.go(`/game?${this.seed}`);
  }
  /** 첫 화면에서 시작을 눌러 판으로 간다. edit: 판을 시작한 뒤 저장을 고쳐 다시 연다. */
  async play(opts, edit) {
    await this.start(opts); await this.key('Enter'); await sleep(200);
    if (edit) { await this.reopen(edit); await this.key('Enter'); await sleep(200); } // 켜면 첫 화면이라 이어 하기를 누른다
  }
  /** 짝이 가장 많이 사라지는 칸을 눌러 지운다. 자리는 ImageMatchWeb 의 Layout.ts 와 같은 셈이다. */
  async match(last = false) {
    const { board: B, ice } = (await this.saved()).gameState.board, { w, h } = this, frozen = new Set(ice.map(String));
    let best = null;
    for (let y = 0; y < 12; y++) for (let x = 0; x < 8; x++) if (!B[y][x] && !frozen.has(`${x},${y}`)) {
      const seen = [[1, 0], [-1, 0], [0, 1], [0, -1]].map(([dx, dy]) => { let i = x + dx, j = y + dy; while (B[j]?.[i] === 0) { i += dx; j += dy; } return B[j]?.[i]; }).filter(t => t && t !== 200); // 200 은 돌
      const k = seen.filter((t, i) => seen.indexOf(t) !== i).length, mid = -Math.hypot(x - 3.5, y - 5); // 마지막 것은 글이 잘 보이게 가운데에서 가까운 칸
      const good = last ? mid + k : k * 100 + mid;
      if (k && (!best || good > best.good)) best = { x, y, good };
    }
    if (!best) throw new Error('지울 짝이 없다');
    const tall = Math.min(Math.floor((w - 4) / 8), Math.floor(h / 15.9)), side = Math.min(Math.floor(w / 16.4), Math.floor(h / 12.6)), wide = side > tall, bs = wide ? side : tall;
    const x0 = Math.floor((w - bs * 8) / 2), y0 = Math.floor(wide ? (h - bs * 12) / 2 : (h - bs * 15.9) / 2 + bs * 2.15);
    await this.tap(x0 + (best.x + 0.5) * bs, y0 + (best.y + 0.5) * bs);
  }
  /** n 번 지우고, 마지막 것이 터지는 순간에 멈춘다. */
  async combo(n) { for (let i = 1; i < n; i++) { await this.match(); await sleep(620); } await this.js('stopAfterTap(400)'); await this.match(true); await sleep(700); }
}

/** 글쇠로 단추를 고른다. 첫 글쇠는 커서를 보이기만 하고, 다 고른 뒤에는 커서를 감춘다. */
const choose = async (p, ...keys) => { await p.key('ArrowDown', ...keys, 'Enter'); await sleep(500); await p.tap(p.w / 2, 1); await sleep(200); };
const scene = {
  combo: async p => { await p.play({ who: 'bohee', stage: 18 }); await p.combo(4); },
  logo: async p => { await p.start({ who: 'jihee', stage: 27 }); },
  stages: async p => { await p.start({ who: 'jihee', stage: 36 }); await choose(p, 'ArrowDown', 'ArrowRight'); await choose(p, 'ArrowLeft'); },
  obstacles: async p => { await p.play({ who: 'seunghwa', stage: 47, score: 71900, hint: 9 }); await p.combo(3); },
  daily: async p => { await p.start({ who: 'younghee' }); await p.key('ArrowDown', 'ArrowDown', 'Enter'); await sleep(300); await p.key('Enter'); await sleep(300); await p.key('KeyH'); await p.tap(1, 1); await sleep(300); },
  // 마지막 한 짝만 남겨 두고, 실제로 눌러 끝낸다
  clear: async p => {
    await p.play({ who: 'dongsu', stage: 47, score: 51800 }, g => { const b = g.board; b.board = b.board.map(r => r.map(() => 0)); b.board[5][2] = b.board[5][5] = 61; b.ice = []; b.blockCount = 2; });
    await p.match(); await sleep(1500);
  },
  characters: async p => { await p.start({ who: 'jia' }); await choose(p, 'ArrowDown', 'ArrowDown'); },
  turned: async p => { await p.play({ who: 'chaewon', stage: 26, score: 30440 }); await p.combo(3); },
};
const SHOTS = [
  ['01_combo', 'combo'], ['02_logo', 'logo'], ['03_stages', 'stages'], ['04_obstacles', 'obstacles'],
  ['05_daily', 'daily'], ['06_clear', 'clear'], ['07_characters', 'characters'], ['08_turned', 'turned'],
].flatMap(([name, s]) => [
  [`phone_${name}`, s, name.startsWith('08') ? PHONE_WIDE : PHONE], [`tablet_${name}`, s, name.startsWith('08') ? TAB_TALL : TAB],
]).filter(([n]) => !only.length || only.some(o => n.includes(o)));

fs.mkdirSync(OUT, { recursive: true });
const server = http.createServer((q, r) => { r.setHeader('content-type', 'text/html'); r.end(q.url.startsWith('/game') ? GAME : '<!doctype html>'); });
await new Promise(ok => server.listen(0, '127.0.0.1', ok));
// 저장이 섞이지 않도록 장면마다 출처(호스트 이름)를 달리한다. 보이지 않는 탭은 느려지므로 크롬을 따로 띄운다.
const shoot = async ([name, s, size]) => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'imagematch-shots-'));
  const chrome = spawn(CHROME, ['--headless=new', '--remote-debugging-port=0', `--user-data-dir=${dir}`, '--mute-audio', '--hide-scrollbars', 'about:blank'], { stdio: 'ignore' });
  try {
    let port = null; for (let i = 0; i < 100 && !port; i++) { await sleep(100); try { port = fs.readFileSync(path.join(dir, 'DevToolsActivePort'), 'utf8').split('\n')[0]; } catch { /* 아직 */ } }
    const p = await Page.open(port, `http://127.0.0.1:${server.address().port}`, size);
    await scene[s](p);
    const { data } = await p.send('Page.captureScreenshot', { format: 'png' });
    fs.writeFileSync(path.join(OUT, `${name}.png`), Buffer.from(data, 'base64'));
    console.log(name, size[0] * size[2] + '×' + size[1] * size[2], p.errors.length ? p.errors : ''); if (p.errors.length) process.exitCode = 1;
  } finally {
    const gone = new Promise(ok => chrome.once('exit', ok)); chrome.kill(); await gone;
    try { fs.rmSync(dir, { recursive: true, force: true, maxRetries: 10, retryDelay: 200 }); } catch { /* 크롬이 아직 쥐고 있으면 임시 폴더에 남는다 */ }
  }
};
// 한꺼번에 네 장씩
const queue = [...SHOTS]; await Promise.all(Array.from({ length: 4 }, async () => { while (queue.length) { const one = queue.shift(); try { await shoot(one); } catch (e) { console.error(one[0], e); process.exitCode = 1; } } }));
server.close(); process.exit();
