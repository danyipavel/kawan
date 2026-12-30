// Every contact carries the page it was taken from and the day it was read.
// `confirmed` stays null until a person in the city has checked it (rule P9).
export const CHECKED = '30 Dec 2026';

export const CITIES = {
  canggu: { name: 'Canggu', full: 'Canggu, Bali', tz: 'Asia/Makassar' },
  other: { name: 'Elsewhere', full: 'Somewhere else', tz: null },
};

export const CONTACTS = {
  emergency: {
    kind: 'crisis', icon: 'phone', name: 'Emergency 112',
    sub: 'Life in danger, or you might hurt yourself', phone: '112', always: true,
    source: 'https://kabardenpasar.com/utama/bali-resmi-terapkan-layanan-nomor-tunggal-panggilan-darurat-112-bebas-pulsa-aktif-24-jam/',
  },
  bimc: {
    kind: 'doctor', icon: 'first-aid', name: 'BIMC Hospital Kuta', role: 'Hospital and emergency room',
    sub: '+62 361 761 263, open 24 h. Go here if 112 fails', phone: '+62361761263', phoneText: '+62 361 761 263',
    whatsapp: '6281139608500', map: 'BIMC Hospital Kuta, Jl. Bypass Ngurah Rai No.100X, Kuta 80361, Bali',
    address: 'Jl. Bypass Ngurah Rai No. 100X, Kuta', always: true, site: 'https://bimcbali.com/',
    source: 'https://bimcbali.com/bimc-hospital-kuta/24-hours-accident-medical-center',
    confirmed: null,
  },
  healing119: {
    kind: 'crisis', icon: 'phone-call', name: 'Healing119',
    sub: '119, then press 8. Open 24 h, mostly Indonesian', phone: '119', always: true,
    source: 'https://findahelpline.com/countries/id', confirmed: null,
  },
  bisa: {
    kind: 'crisis', icon: 'whatsapp-logo', name: 'BISA Helpline',
    sub: 'WhatsApp, weekdays 9:00–20:30. Ask for English', whatsapp: '6282266307340',
    hours: { days: [1, 2, 3, 4, 5], from: 9 * 60, to: 20 * 60 + 30 },
    source: 'https://www.bersamabisafoundation.org/', confirmed: null,
  },
  psychologyBali: {
    kind: 'talk', icon: 'chat-circle-text', name: 'Psychology Bali', role: 'Psychologist in Canggu',
    sub: 'Free 15 min call, then $75', whatsapp: '6282144336288',
    about: 'Dr. Yulia Craine works with individuals, couples and families, in English and Russian.',
    facts: [
      ['First call', '15 min, free'],
      ['One person', '$75 for 55 min'],
      ['Couple', '$95 for 55 min'],
      ['Training', 'PhD in counselling psychology, as stated on the website'],
      ['Licence', 'Not confirmed. Ask before you book'],
      ['Address', 'Central Canggu. Ask for it when you book'],
    ],
    site: 'https://www.psychologybali.com/', source: 'https://www.psychologybali.com/therapy-fees', confirmed: null,
  },
  nusaMedica: {
    kind: 'doctor', icon: 'stethoscope', name: 'Nusa Medica Canggu', role: 'Doctor, walk-in clinic',
    sub: 'Doctor in Canggu, open 24 h', phone: '+6281805900100', phoneText: '+62 818 0590 0100',
    map: 'Nusa Medica Clinic Canggu, Jl. Pantai Batu Bolong No.34, Canggu, Bali',
    address: 'Jl. Pantai Batu Bolong No. 34, Canggu', always: true,
    facts: [['Price', 'Not published. Ask before the visit']],
    site: 'https://nusamedica.com/', source: 'https://lokasibali.com/lokasi/nusa-medica-clinic-canggu', confirmed: null,
  },
  meetups: {
    kind: 'people', icon: 'users-three', name: 'Tech and nomad evenings', role: 'Meetup in Canggu. It is not therapy',
    sub: 'Free entry, check the next date',
    about: 'Bali Startup & Tech runs talks on Wednesdays and a dinner once a month. Check the next date before you go.',
    facts: [['Price', 'Free entry, you buy your own food or drink'], ['Sign up', 'Needed, places are limited']],
    site: 'https://www.meetup.com/bali-start-ups-tech-community/', source: 'https://www.meetup.com/bali-start-ups-tech-community/', confirmed: null,
  },
};

export const ONLINE = {
  complicated: {
    name: 'It’s Complicated', price: '€40–300', per: 'per session',
    sub: 'From €40 per session, in English',
    facts: [['You pay', 'Your therapist, per session'], ['Languages', 'English and 60+ more']],
    url: 'https://complicated.life/en/english-speaking-therapists', source: 'https://complicated.life/facts',
  },
  hedepy: {
    name: 'Hedepy', price: '€40–75', per: 'for 50 min',
    sub: 'From €40 for 50 min',
    couples: 'Couples from €79 for 90 min',
    facts: [['You pay', 'Per session or monthly plan'], ['Couples', 'From €79 for 90 min']],
    url: 'https://hedepy.com/pricelist', source: 'https://hedepy.com/pricelist',
  },
  betterhelp: {
    name: 'BetterHelp', price: '$70–100', per: 'per week, US price',
    sub: '$70–100 per week, US price',
    facts: [['You pay', 'Subscription, cancel any time'], ['Price here', 'Can differ outside the US']],
    url: 'https://www.betterhelp.com/', source: 'https://www.betterhelp.com/advice/psychology/how-much-does-betterhelp-cost/',
  },
};

const talk = { contact: 'psychologyBali', title: 'Talk to a psychologist', sub: 'Free 15 min call, then $75' };
const online = { online: 'complicated', title: 'Talk to a therapist online', sub: 'From €40, in English' };
const couples = { online: 'hedepy', title: 'Couples therapy online', sub: 'From €79 for 90 min' };
const cards = { route: 'reflect', title: 'Five questions for yourself', sub: 'About 3 minutes' };
const people = { contact: 'meetups', title: 'Meet people nearby', sub: 'Free entry, check the next date' };
const doctor = { contact: 'nusaMedica', title: 'See a doctor first', sub: 'Rule out a physical cause' };
const compare = { route: 'online', title: 'Compare online therapy', sub: 'Prices and languages' };
const crisis = { route: 'help', title: 'If it gets too much', sub: 'Crisis lines and hospitals' };

// now = one small step, go = best match, more = two alternatives (rule P7).
export const TOPICS = {
  stress: { icon: 'fire', name: 'Stress and burnout', now: { title: '10 minutes outside', sub: 'Leave the laptop and phone' }, go: talk, more: [online, cards] },
  lonely: { icon: 'users-three', name: 'Loneliness', now: { title: 'Message someone you miss', sub: 'One line is enough' }, go: people, more: [talk, online] },
  anxiety: { icon: 'wind', name: 'Anxiety and panic', now: { title: 'Breathe slowly', sub: 'One minute, we’ll count', route: 'breathe', cta: 'Start' }, go: talk, more: [online, crisis] },
  sleep: { icon: 'bed', name: 'Sleep', now: { title: 'Screens off an hour before bed', sub: 'Try it tonight' }, go: doctor, more: [talk, cards] },
  relationships: { icon: 'hand-heart', name: 'Relationships', now: { title: 'Write down what you want to say', sub: 'Only if you feel safe with them' }, go: { ...talk, sub: 'Couples too, $95' }, more: [couples, people] },
  unsure: { icon: 'question', name: 'Not sure', now: { title: 'Five questions for yourself', sub: 'About 3 minutes', route: 'reflect', cta: 'Start' }, go: { ...talk, title: 'Free call with a psychologist', sub: '15 min to find out what helps' }, more: [online, people] },
};

/** Returns { now, go, more } for a topic, a form (person, online, any) and a city. */
export function recommend(topicId, form, cityId) {
  const t = TOPICS[topicId];
  const local = cityId !== 'other';
  let options = [t.go, ...t.more];
  if (form === 'online' || !local) {
    const best = options.find((o) => o.online) || online;
    // A physical cause of poor sleep comes first even for people who prefer online.
    options = topicId === 'sleep' && local ? [t.go, best, ...t.more] : [best, ...options.filter((o) => o !== best)];
  }
  if (!local) options = options.filter((o) => !o.contact);
  if (topicId === 'sleep' && !local) options.unshift({ title: 'See a local doctor first', sub: 'To rule out a physical cause' });
  for (const extra of [cards, compare, crisis]) {
    if (options.length < 3 && !options.includes(extra) && t.now.route !== extra.route) options.push(extra);
  }
  return { now: t.now, go: options[0], more: options.slice(1, 3) };
}

export const REFLECT = [
  'What took most of your energy this week?',
  'When did you last feel rested?',
  'Who would you like to hear from?',
  'What could wait until next week?',
  'What is one thing that would make tomorrow easier?',
];

export const FRIEND_STEPS = [
  { title: 'Is their life in danger? Call 112', sub: 'If it doesn’t work, ask anyone nearby for the local number', call: true },
  { title: 'Stay with them', sub: 'If it’s safe for you. Or stay on the phone' },
  { title: 'Ask directly', sub: '“Are you thinking about suicide?” Asking does not plant the idea' },
  { title: 'Listen', sub: 'No arguing, no promises to keep it secret' },
  { title: 'Get help together', sub: 'Go to the hospital or call a crisis line with them' },
];

/** Open state in the contact's own city. `now` is injectable for tests. */
export function isOpen(contact, tz, now = new Date()) {
  if (contact.always) return true;
  if (!contact.hours || !tz) return null;
  const parts = Object.fromEntries(new Intl.DateTimeFormat('en-GB', { timeZone: tz, weekday: 'short', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).formatToParts(now).map((p) => [p.type, p.value]));
  const day = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'].indexOf(parts.weekday);
  const min = Number(parts.hour) * 60 + Number(parts.minute);
  return contact.hours.days.includes(day) && min >= contact.hours.from && min < contact.hours.to;
}
