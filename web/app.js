import { ICONS } from './icons.js';
import { CHECKED, CITIES, CONTACTS, ONLINE, TOPICS, REFLECT, FRIEND_STEPS, recommend, isOpen } from './data.js';

const root = document.getElementById('app');

// --- State ---------------------------------------------------------------
// Answers live in sessionStorage: this tab only, gone when it closes, never sent.
// Only the city is remembered between visits.
const memory = {}; // Used when the browser blocks storage.
const store = {
  get(area, key) { try { return window[area].getItem(key) ?? memory[key] ?? null; } catch { return memory[key] ?? null; } },
  set(area, key, value) { memory[key] = value; try { window[area].setItem(key, value); } catch { /* blocked */ } },
};
const answers = {
  get topic() { const t = store.get('sessionStorage', 'topic'); return t in TOPICS ? t : null; },
  set topic(v) { store.set('sessionStorage', 'topic', v); },
  get form() { return store.get('sessionStorage', 'form') || 'person'; },
  set form(v) { store.set('sessionStorage', 'form', v); },
};

function readQr() {
  const query = new URLSearchParams(location.search);
  if (query.has('c')) {
    const c = query.get('c').toLowerCase();
    store.set('localStorage', 'city', Object.hasOwn(CITIES, c) ? c : 'other');
  }
  if (location.search) history.replaceState(null, '', location.pathname + location.hash);
}
// Without a QR code or a choice, local numbers are shown only to phones on Bali time.
const cityId = () => { const c = store.get('localStorage', 'city'); if (c && Object.hasOwn(CITIES, c)) return c; return Intl.DateTimeFormat().resolvedOptions().timeZone === 'Asia/Makassar' ? 'canggu' : 'other'; };
const city = () => CITIES[cityId()];

// --- Pieces --------------------------------------------------------------
const icon = (name, size = 22) => `<svg class="i" width="${size}" height="${size}" viewBox="0 0 256 256" fill="currentColor" aria-hidden="true">${ICONS[name]}</svg>`;
const PALM = '<svg width="20" height="20" viewBox="8 8 86 86" fill="currentColor" aria-hidden="true"><path d="M54 40C66 30 80 31 90 41C79 37 66 37 54 40Z"/><path d="M54 40C42 28 26 29 14 39C27 35 41 36 54 40Z"/><path d="M54 40C58 25 69 16 82 14C71 21 62 29 54 40Z"/><path d="M54 40C48 25 37 16 24 16C35 22 45 30 54 40Z"/><path d="M54 40C68 44 77 54 79 67C72 57 64 48 54 40Z"/><path d="M54 40C40 45 31 55 30 68C37 58 45 48 54 40Z"/><path d="M50 90C48 72 49 56 54 41" fill="none" stroke="currentColor" stroke-width="6.5" stroke-linecap="round"/></svg>';
const logo = () => `<a class="logo" href="#start"><span class="mark">${PALM}</span>Matara</a>`;
const back = () => `<button class="round" data-back aria-label="Back">${icon('arrow-left', 20)}</button>`;
const lifebuoy = () => `<a class="round" href="#help" aria-label="Help now">${icon('lifebuoy', 20)}</a>`;
const cityPill = () => `<a class="pill" href="#city" aria-label="Your city: ${city().full}. Change">${icon('map-pin-fill', 18)}${city().name}${icon('caret-down', 14)}</a>`;
const bar = (left, middle = '', right = lifebuoy()) => `<header class="bar">${left}<span class="grow">${middle}</span>${right}</header>`;
const progress = (n) => `<div class="progress" role="img" aria-label="Step ${n} of 3">${[1, 2, 3].map((i) => `<i class="${i <= n ? 'on' : ''}"></i>`).join('')}</div>`;
const two = (a, b) => `<h1 class="big" tabindex="-1">${a}<br><span>${b}</span></h1>`;
const title = (t, label = '') => `<div class="title">${label ? `<p>${label}</p>` : ''}<h1 tabindex="-1">${t}</h1></div>`;
const text = (t, sub) => `<span class="text"><b>${t}</b>${sub ? `<small>${sub}</small>` : ''}</span>`;
const ext = 'target="_blank" rel="noopener noreferrer"';
const checked = () => (cityId() === 'other' ? '' : `<p class="note">Found online ${CHECKED}. Not yet confirmed by someone in ${city().name}.</p>`);
const mapUrl = (c) => `https://www.google.com/maps/search/?api=1&query=${encodeURIComponent(c.map)}`;
const waUrl = (c) => `https://wa.me/${c.whatsapp}`;

const link = (href, ic, t, sub) => `<a class="card row" href="${href}"><span class="ic">${icon(ic)}</span>${text(t, sub)}${icon('caret-right', 20)}</a>`;

function target(option) {
  if (option.contact) return `href="#place-${option.contact}"`;
  if (option.online) return `href="${ONLINE[option.online].url}" ${ext}`;
  if (option.route) return `href="#${option.route}"`;
  return null;
}

function tabs(active) {
  const items = [['', 'house', 'Home'], ['places', 'map-trifold', 'Places'], ['online', 'video-camera', 'Online'], ['reflect', 'notebook', 'Reflect']];
  // The check-in is the entry; Home has its own route.
  return `<nav class="tabs" aria-label="Main">${items.map(([r, ic, t]) => {
    const on = r === active;
    return `<a href="#${r || 'home'}" ${on ? 'aria-current="page"' : ''}>${icon(on ? `${ic}-fill` : ic, 24)}${t}</a>`;
  }).join('')}</nav>`;
}

// --- Screens -------------------------------------------------------------
const screens = {
  // C1
  start: () => ({ html: `${bar(logo(), '', cityPill() + lifebuoy())}
    <div class="hero hero-start"><img src="img/loving.svg" alt=""></div>
    ${two('Hey. Is everything', 'okay?')}
    <div class="stack">
      ${link('#home', 'smiley', 'Yes, just looking', 'Show me what’s here')}
      ${link('#topic', 'cloud-rain', 'Not really', 'I’d like some help')}
      ${link('#help', 'lifebuoy', 'I need help now', 'Hospitals and crisis lines')}
    </div>
    <p class="note">Anonymous. No account, your answers stay on this phone.</p>` }),

  // C2
  topic: () => ({ html: `${bar(back())}${progress(2)}
    ${two('What do you want', 'help with?')}
    <form id="topic">
      <fieldset class="tiles"><legend class="sr">Topic</legend>
        ${Object.entries(TOPICS).map(([id, t]) => `<label class="tile"><input type="radio" name="topic" value="${id}" ${answers.topic === id ? 'checked' : ''}><span class="ic small">${icon(t.icon, 18)}</span><b>${t.name}</b></label>`).join('')}
      </fieldset>
      <fieldset class="seg"><legend>How would you like it?</legend>
        ${[['person', 'In person'], ['online', 'Online'], ['any', 'Either']].map(([v, t]) => `<label><input type="radio" name="form" value="${v}" ${answers.form === v ? 'checked' : ''}><span>${t}</span></label>`).join('')}
      </fieldset>
      <div class="cta"><button type="button" class="button" ${answers.topic ? '' : 'disabled'}>Show me</button><a class="quiet" href="#home">Skip</a></div>
    </form>`,
    ready() {
      const form = document.getElementById('topic');
      form.addEventListener('change', () => {
        const data = new FormData(form);
        if (data.get('topic')) answers.topic = data.get('topic');
        answers.form = data.get('form');
        form.querySelector('.button').disabled = !data.get('topic');
      });
      form.querySelector('.button').addEventListener('click', () => { location.hash = '#next'; });
    } }),

  // C3
  next: () => {
    if (!answers.topic) return { redirect: '#topic' };
    const r = recommend(answers.topic, answers.form, cityId());
    const step = (n, o, cta) => {
      const t = target(o);
      return `<li class="card row"><span class="num">${n}</span>${text(o.title, o.sub)}${t ? `<a class="button small" ${t} aria-label="${cta}: ${o.title}">${cta}</a>` : ''}</li>`;
    };
    return { html: `${bar(back())}${progress(3)}
      ${title('Your next steps', TOPICS[answers.topic].name)}
      <ol class="stack">
        ${step(1, r.now, r.now.cta)}
        ${step(2, r.go, r.go.online ? 'Open' : 'Contact')}
      </ol>
      <h2>Or try this</h2>
      <div class="card list">${r.more.map((o) => { const t = target(o); return t ? `<a class="row" ${t}>${text(o.title, o.sub)}${icon('caret-right', 20)}</a>` : `<div class="row">${text(o.title, o.sub)}</div>`; }).join('')}</div>
      <a class="quiet" href="#home">${cityId() === 'other' ? 'See everything' : `See everything in ${city().name}`}</a>` };
  },

  // 04
  home: () => {
    const local = cityId() !== 'other';
    const mini = (id) => { const c = CONTACTS[id]; return `<a class="card mini" href="#place-${id}"><span class="row"><span class="ic">${icon(c.icon)}</span>${text(c.name, c.role)}</span><span class="open"><i></i>Open 24 hours</span></a>`; };
    return { html: `${bar(logo(), '', cityPill() + lifebuoy())}
      ${two('Good care,', local ? 'close to you.' : 'wherever you are.')}
      <a class="hero hero-home" href="#topic"><img src="img/meditating.svg" alt=""><span class="lead">Not sure where to start?</span><span class="count"><b>2</b> questions</span><span class="button small arrow">Check in<i>${icon('arrow-up-right', 16)}</i></span></a>
      ${local ? `<div class="head"><h2>Open now</h2><a href="#places">See all</a></div><div class="scroll" tabindex="0" role="region" aria-label="Open now">${mini('nusaMedica')}${mini('bimc')}</div>`
        : `<div class="stack">${link('#online', 'video-camera', 'Talk to someone online', 'From €40 per session')}</div><p class="note">We haven’t mapped your city yet.</p>`}
      <div class="stack">${link('#help', 'lifebuoy', 'Need help now?', 'Hospitals and crisis lines')}</div>`, tab: '' };
  },

  // 02, rule P4: no partners, no cookies, works offline
  help: () => {
    const row = (id) => {
      const c = CONTACTS[id]; const open = isOpen(c, city().tz);
      const actions = [
        c.map && `<a class="round soft" href="${mapUrl(c)}" ${ext} aria-label="Route to ${c.name}">${icon('navigation-arrow', 20)}</a>`,
        c.phone ? `<a class="chip" href="tel:${c.phone}" aria-label="Call ${c.name}">Call</a>` : `<a class="chip" href="${waUrl(c)}" ${ext} aria-label="Message ${c.name} on WhatsApp">Chat</a>`,
      ].filter(Boolean).join('');
      const state = c.hours ? `<small class="state">${open ? '<i></i>Open now' : 'Closed now'}</small>` : '';
      return `<div class="row"><span class="ic">${icon(c.icon)}</span><span class="text"><b>${c.name}</b><small>${c.sub}</small>${state}</span>${actions}</div>`;
    };
    const anywhere = `<a class="row" href="https://findahelpline.com" ${ext}><span class="ic">${icon('globe-hemisphere-west')}</span>${text('Find A Helpline', cityId() === 'other' ? 'Free crisis lines by country' : 'More crisis lines, by country')}${icon('caret-right', 20)}</a>`;
    const friend = `<a class="row" href="#friend"><span class="ic">${icon('users-three')}</span>${text('I’m helping someone else', 'What to do right now')}${icon('caret-right', 20)}</a>`;
    const generic = `<div class="row"><span class="ic">${icon('phone')}</span>${text('Emergency 112', 'Works from mobiles in many countries. If not, ask anyone nearby for the local number')}<a class="chip" href="tel:112" aria-label="Call 112">Call</a></div>`;
    return { html: `${bar(back(), '', cityPill())}
      ${two('Help now.', 'You’re not alone.')}
      <div class="card list">${cityId() === 'other' ? generic + anywhere + friend : ['emergency', 'bimc', 'healing119', 'bisa'].map(row).join('') + friend + anywhere}</div>
      ${cityId() === 'other' ? '<p class="note">We haven’t checked contacts in your city yet. Links need internet.</p>' : checked()}` };
  },

  // 03
  friend: () => ({ html: `${bar(back())}
    ${title('Helping someone')}
    <ol class="stack">${FRIEND_STEPS.map((s, i) => `<li class="card row"><span class="num">${i + 1}</span>${text(s.title, s.sub)}${s.call ? '<a class="button small" href="tel:112" aria-label="Call 112">Call</a>' : ''}</li>`).join('')}</ol>
    <a class="quiet" href="#help">Hospitals and crisis lines</a>` }),

  // 05
  places: () => {
    if (cityId() === 'other') return { redirect: '#online' };
    const ids = ['psychologyBali', 'nusaMedica', 'bimc', 'meetups'];
    return { html: `${bar(logo(), '', cityPill() + lifebuoy())}
      ${title(`Help in ${city().name}`)}
      <fieldset class="filters"><legend class="sr">Show</legend>${[['all', 'All'], ['talk', 'Talk'], ['doctor', 'Doctor'], ['people', 'People']].map(([v, t], i) => `<label><input type="radio" name="kind" value="${v}" ${i ? '' : 'checked'}><span>${t}</span></label>`).join('')}</fieldset>
      <div class="card list" id="list">${ids.map((id) => { const c = CONTACTS[id]; return `<a class="row" data-kind="${c.kind}" href="#place-${id}"><span class="ic">${icon(c.icon)}</span>${text(c.name, c.sub)}${icon('caret-right', 20)}</a>`; }).join('')}</div>
      ${checked()}`, tab: 'places',
      ready() {
        root.querySelector('.filters').addEventListener('change', (e) => {
          for (const row of root.querySelectorAll('#list .row')) row.hidden = e.target.value !== 'all' && row.dataset.kind !== e.target.value;
        });
      } };
  },

  // 06
  place: (id) => {
    const c = Object.hasOwn(CONTACTS, id || '') ? CONTACTS[id] : null;
    if (!c || !c.role) return { redirect: '#places' };
    const facts = [...(c.always ? [['Hours', 'Open 24 hours']] : []), ...(c.address ? [['Address', c.address]] : []), ...(c.facts || [])];
    const main = c.whatsapp && !c.phone ? `<a class="button" href="${waUrl(c)}" ${ext}>${icon('whatsapp-logo', 20)}Message on WhatsApp</a>`
      : c.phone ? `<a class="button" href="tel:${c.phone}">${icon('phone', 20)}Call ${c.phoneText}</a>`
        : `<a class="button" href="${c.site}" ${ext}>See dates</a>`;
    return { html: `${bar(back())}
      ${title(c.name, c.role)}
      ${c.about ? `<p class="body">${c.about}</p>` : ''}
      <dl class="card facts">${facts.map(([k, v]) => `<div><dt>${k}</dt><dd>${v}</dd></div>`).join('')}</dl>
      <div class="cta">${main}<span class="links">${c.map ? `<a class="quiet" href="${mapUrl(c)}" ${ext}>Route</a>` : ''}<a class="quiet" href="${c.site}" ${ext}>Website</a></span></div>
      <p class="note">Found online ${CHECKED} (<a href="${c.source}" ${ext}>source</a>). Not yet confirmed by someone in ${CITIES.canggu.name}.</p>` };
  },

  // 07
  online: () => ({ html: `${bar(logo(), '', lifebuoy())}
    ${title('Therapy online')}
    <div class="stack">${Object.values(ONLINE).map((o) => `<section class="card offer"><div class="row"><span class="text"><h2>${o.name}</h2><small><b>${o.price}</b> ${o.per}</small></span><a class="button small" href="${o.url}" ${ext} aria-label="Open ${o.name}">Open</a></div><dl>${o.facts.map(([k, v]) => `<div><dt>${k}</dt><dd>${v}</dd></div>`).join('')}</dl></section>`).join('')}</div>
    <p class="note">Prices from their websites, ${CHECKED}. Nobody pays to be listed here.</p>`, tab: 'online' }),

  reflect: () => ({ html: `${bar(logo(), '', lifebuoy())}
    <div class="reflect"><p id="count"></p><h1 tabindex="-1" id="question" aria-live="polite"></h1></div>
    <div class="cta"><button class="button" id="more">Next</button></div>
    <p class="note">Just think about it, or write it on paper. Nothing is saved.</p>`, tab: 'reflect',
    ready() {
      let i = 0;
      const show = () => {
        document.getElementById('count').textContent = `${i + 1} of ${REFLECT.length}`;
        document.getElementById('question').textContent = REFLECT[i];
        document.getElementById('more').textContent = i === REFLECT.length - 1 ? 'Done' : 'Next';
      };
      document.getElementById('more').addEventListener('click', () => {
        if (i < REFLECT.length - 1) { i += 1; show(); } else location.hash = answers.topic ? '#next' : '#home';
      });
      show();
    } }),

  breathe: () => ({ html: `${bar(back())}
    <div class="breathe"><div class="circle" aria-hidden="true"></div><h1 tabindex="-1" id="phase">One slow minute</h1><p id="left">In for 4, out for 6</p></div>
    <div class="cta"><button class="button" id="go">Start</button></div>
    <p class="note">Stop if you feel dizzy. Chest pain? Get medical help now.</p>`,
    ready() {
      const [phase, left, go, circle] = [document.getElementById('phase'), document.getElementById('left'), document.getElementById('go'), root.querySelector('.circle')];
      let timer;
      const stop = (label) => { clearInterval(timer); timer = null; circle.className = 'circle'; phase.textContent = label; left.textContent = 'In for 4, out for 6'; go.textContent = 'Again'; };
      go.addEventListener('click', () => {
        if (timer) { stop('One slow minute'); return; }
        const began = Date.now(); go.textContent = 'Stop';
        const tick = () => {
          const s = Math.floor((Date.now() - began) / 1000);
          if (s >= 60) { stop('Well done'); return; }
          const isIn = s % 10 < 4;
          circle.className = `circle ${isIn ? 'in' : 'out'}`;
          phase.textContent = isIn ? 'Breathe in' : 'Breathe out';
          left.textContent = String(isIn ? 4 - (s % 10) : 10 - (s % 10));
        };
        tick(); timer = setInterval(tick, 250);
      });
      return () => clearInterval(timer);
    } }),

  city: () => ({ html: `${bar(back())}
    ${title('Where are you?')}
    <div class="card list">${Object.entries(CITIES).map(([id, c]) => `<button class="row" data-city="${id}" aria-pressed="${id === cityId()}">${text(c.full, id === 'other' ? 'Online help and crisis lines by country' : '')}${id === cityId() ? icon('check', 20) : ''}</button>`).join('')}</div>
    <p class="note">We only keep your city, and only on this phone.</p>`,
    ready() {
      for (const b of root.querySelectorAll('[data-city]')) b.addEventListener('click', () => { store.set('localStorage', 'city', b.dataset.city); goBack(); });
    } }),
};

// --- Router --------------------------------------------------------------
let cleanup; let depth = 0; let first = true;
function goBack() { if (depth > 0) { depth -= 2; history.back(); } else location.hash = '#start'; }

function render() {
  const [name = '', arg] = location.hash.slice(1).split('-');
  const screen = Object.hasOwn(screens, name || 'start') ? screens[name || 'start'] : screens.start;
  const view = screen(arg);
  if (view.redirect) { location.replace(view.redirect); return; }
  cleanup?.();
  root.innerHTML = `<main class="${view.tab !== undefined ? 'has-tabs' : ''}">${view.html}</main>${view.tab !== undefined ? tabs(view.tab) : ''}`;
  cleanup = view.ready?.() || null;
  scrollTo(0, 0);
  if (!first) root.querySelector('h1')?.focus({ preventScroll: true });
  first = false;
}

root.addEventListener('click', (e) => { if (e.target.closest('[data-back]')) goBack(); });
addEventListener('hashchange', () => { depth = Math.max(0, depth + 1); render(); });

readQr();
render();
if ('serviceWorker' in navigator) navigator.serviceWorker.register('sw.js').catch(() => {});
