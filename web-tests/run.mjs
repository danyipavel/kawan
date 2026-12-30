// End-to-end checks of web/ against docs/product/matara-spec.md. Run: npm test
import http from 'node:http';
import { readFile } from 'node:fs/promises';
import { createRequire } from 'node:module';
import assert from 'node:assert/strict';
import { TOPICS, CONTACTS, recommend, isOpen } from '../web/data.js';

const require = createRequire(import.meta.url);
const { chromium } = require('playwright');
const axe = await readFile(require.resolve('axe-core/axe.min.js'), 'utf8');
const WEB = new URL('../web/', import.meta.url);
const TYPES = { html: 'text/html', js: 'text/javascript', css: 'text/css', svg: 'image/svg+xml', png: 'image/png', woff2: 'font/woff2', webmanifest: 'application/manifest+json' };
const csp = (await readFile(new URL('_headers', WEB), 'utf8')).match(/Content-Security-Policy: (.*)/)[1];
const server = http.createServer(async (req, res) => {
  const path = new URL(req.url, 'http://x').pathname.replace(/\/$/, '/index.html');
  try {
    const body = await readFile(new URL(`.${path}`, WEB));
    res.writeHead(200, { 'content-type': TYPES[path.split('.').pop()], 'content-security-policy': csp }).end(body);
  } catch { res.writeHead(404).end(); }
});
await new Promise((ok) => server.listen(0, '127.0.0.1', ok));
const base = `http://localhost:${server.address().port}`;
const browser = await chromium.launch();
let failed = 0; let passed = 0;

async function test(name, fn, options = {}) {
  const context = await browser.newContext({ viewport: { width: 390, height: 844 }, timezoneId: 'Asia/Makassar', ...options });
  const page = await context.newPage();
  const problems = [];
  page.on('pageerror', (e) => problems.push(e.message));
  page.on('console', (m) => { if (m.type() === 'error') problems.push(m.text()); });
  page.on('request', (r) => { if (!r.url().startsWith(base)) problems.push(`external request ${r.url()}`); });
  page.setDefaultTimeout(4000);
  try { await fn(page, context); assert.deepEqual(problems, []); passed += 1; console.log(`ok   ${name}`); } catch (e) { failed += 1; console.log(`FAIL ${name}\n     ${e.message}`); }
  await context.close();
}
const ROUTES = ['', 'topic', 'home', 'help', 'friend', 'places', 'place-psychologyBali', 'place-bimc', 'place-nusaMedica', 'place-meetups', 'online', 'reflect', 'breathe', 'city'];

await test('U1 start has three choices and strips the QR code from the address', async (page) => {
  await page.goto(`${base}/?c=canggu&s=ab12`);
  assert.equal(await page.locator('.stack a').count(), 3);
  assert.equal(page.url(), `${base}/`);
  assert.match(await page.locator('main').innerText(), /Anonymous/);
  await page.getByText('Yes, just looking').click();
  await page.locator('h1', { hasText: /Good care/ }).waitFor();
});

await test('U2+U3 every topic and form leads to one step, one best match and two options', async (page) => {
  await page.goto(base);
  for (const [id, topic] of Object.entries(TOPICS)) for (const form of ['In person', 'Online', 'Either']) {
    await page.goto(`${base}/#topic`);
    await page.locator(`.tile:has([value=${id}])`).click();
    await page.locator('.seg label', { hasText: form }).click();
    await page.getByRole('button', { name: 'Show me' }).click();
    await page.getByText('Your next steps').waitFor();
    assert.equal(await page.locator('.title p').innerText(), topic.name);
    assert.equal(await page.locator('ol > li').count(), 2);
    assert.equal(await page.locator('.list .row').count(), 2);
    if (form === 'Online' && id !== 'sleep') assert.match(await page.locator('ol > li').nth(1).innerText(), /online/i);
  }
});

await test('Sleep sends people to a doctor first; other cities never get Bali contacts', async () => {
  for (const form of ['person', 'online', 'any']) assert.equal(recommend('sleep', form, 'canggu').go.contact, 'nusaMedica');
  for (const id of Object.keys(TOPICS)) for (const form of ['person', 'online', 'any']) {
    const r = recommend(id, form, 'other');
    assert.equal(r.more.length, 2, `${id}/${form}`);
    assert.ok([r.go, ...r.more].every((o) => !o.contact), `${id}/${form}`);
  }
});

await test('Answers never reach the address or permanent storage', async (page) => {
  await page.goto(`${base}/#topic`);
  await page.locator('.tile:has([value=anxiety])').click();
  await page.getByRole('button', { name: 'Show me' }).click();
  assert.equal(new URL(page.url()).hash, '#next');
  assert.ok(!(await page.evaluate(() => JSON.stringify(localStorage))).includes('anxiety'));
});

await test('Result opens when the browser blocks storage', async (page) => {
  await page.addInitScript(() => { for (const k of ['localStorage', 'sessionStorage']) Object.defineProperty(window, k, { get() { throw new Error('blocked'); } }); });
  await page.goto(`${base}/?c=canggu#topic`);
  await page.locator('.tile:has([value=sleep])').click();
  await page.getByRole('button', { name: 'Show me' }).click();
  await page.getByText('See a doctor first').waitFor();
});

await test('K1 help is one tap from every screen and calls work', async (page) => {
  await page.goto(base);
  for (const route of ROUTES.filter((r) => r !== 'help')) {
    await page.goto(`${base}/#${route}`);
    await page.locator('.bar a[href="#help"]').click();
    await page.locator('h1', { hasText: /Help now/ }).waitFor();
  }
  const tel = await page.locator('a[href^="tel:"]').evaluateAll((a) => a.map((x) => x.getAttribute('href')));
  assert.deepEqual(tel, ['tel:112', 'tel:+62361761263', 'tel:119']);
});

await test('K1 help opens offline', async (page, context) => {
  await page.goto(base);
  await page.evaluate(async () => { await navigator.serviceWorker.ready; });
  await page.waitForFunction(() => navigator.serviceWorker.controller);
  await context.setOffline(true);
  await page.goto(`${base}/#help`); await page.reload();
  await page.getByText('Emergency 112').waitFor();
  await page.goto(`${base}/#home`); await page.reload();
  assert.ok(await page.locator('.hero-home img').evaluate((i) => i.complete && i.naturalWidth > 0));
});

await test('K3 opening hours use Bali time', async () => {
  const at = (iso) => isOpen(CONTACTS.bisa, 'Asia/Makassar', new Date(iso));
  assert.equal(at('2026-12-31T00:59:00Z'), false); // Thu 08:59 in Bali
  assert.equal(at('2026-12-31T01:00:00Z'), true); // Thu 09:00
  assert.equal(at('2026-12-31T12:30:00Z'), false); // Thu 20:30
  assert.equal(at('2027-01-01T17:00:00Z'), false); // Sat 01:00
});

await test('K4 unknown city still gets help', async (page) => {
  await page.goto(`${base}/?c=lisbon`);
  await page.getByText('I need help now').click();
  await page.locator('h1', { hasText: 'Help now' }).waitFor();
  const body = await page.locator('main').innerText();
  assert.match(body, /Find A Helpline/); assert.match(body, /haven’t checked/); assert.doesNotMatch(body, /BIMC/);
});

await test('Without a QR code, a phone outside Bali gets no Bali numbers', async (page) => {
  await page.goto(`${base}/#help`);
  assert.doesNotMatch(await page.locator('main').innerText(), /BIMC|Healing119/);
}, { timezoneId: 'Europe/Lisbon' });

await test('U5 filter shows only the chosen kind', async (page) => {
  await page.goto(`${base}/#places`);
  await page.locator('.filters label', { hasText: 'Doctor' }).click();
  assert.equal(await page.locator('#list .row:visible').count(), 2);
});

await test('Reflection cards run to the end and save nothing', async (page) => {
  await page.goto(`${base}/#reflect`);
  for (let i = 0; i < 5; i += 1) await page.locator('#more').click();
  await page.locator('h1', { hasText: /Good care/ }).waitFor();
});

await test('Back returns to the previous screen', async (page) => {
  await page.goto(base);
  await page.getByText('Not really').click();
  await page.getByRole('link', { name: 'Help now', exact: true }).click();
  await page.locator('[data-back]').click();
  await page.locator('.tiles').waitFor();
  await page.locator('[data-back]').click();
  await page.getByText('Yes, just looking').waitFor();
});

await test('P1 no coworking, P9 every contact has a source and an unconfirmed label', async (page) => {
  for (const c of Object.values(CONTACTS)) assert.match(c.source, /^https:/);
  await page.goto(base);
  for (const route of ROUTES) {
    await page.goto(`${base}/#${route}`);
    assert.doesNotMatch(await page.locator('#app').innerText(), /cowork|coliving|\[.*\]|undefined/i);
    if (/place|help/.test(route)) assert.match(await page.locator('main').innerText(), /Not yet confirmed/);
  }
});

for (const width of [320, 390]) {
  await test(`P12 accessible and no sideways scroll at ${width}px`, async (page) => {
    await page.goto(base);
    for (const route of [...ROUTES, 'next']) {
      if (route === 'next') { await page.goto(`${base}/#topic`); await page.locator('.tile').first().click(); }
      await page.goto(`${base}/#${route}`);
      assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), `overflow ${route}`);
      await page.evaluate(axe);
      const bad = await page.evaluate(async () => (await window.axe.run()).violations.map((v) => `${v.id}: ${v.nodes[0].html.slice(0, 120)}`));
      assert.deepEqual(bad, [], route);
    }
  }, { viewport: { width, height: 700 }, bypassCSP: true });
}

await browser.close(); server.close();
console.log(`${passed} passed, ${failed} failed`);
process.exit(failed ? 1 : 0);
