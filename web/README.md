# Matara web app

The nomad-facing PWA from `docs/product/matara-spec.md` (stories U1–U7, K1–K4). Plain HTML, CSS and JavaScript, no build step and no server: answers never leave the phone.

- `data.js`: contacts, topics and routing rules. Every contact has a `source`. Set `confirmed` once a person in the city has checked it.
- `app.js`: screens and router. `styles.css`: the approved look. `icons.js`: Phosphor icons (MIT).
- `sw.js`: precaches the app for offline use. Bump `VERSION` with every release.
- QR link: `/?c=canggu`. An unknown city gets online help and crisis lines by country, never another city's numbers.

Run: `python3 -m http.server -d web 8080`. Test: `cd web-tests && npm install && npm test` (needs Playwright with Chromium).

Deploy: upload `web/` as static files, for example `npx wrangler pages deploy web --project-name=matara-app`. `_headers` keeps the site out of search engines while contacts are unconfirmed.

Not built yet: insurance (U8), reporting an error (U9), reminders, staff and ambassador screens.

Illustrations: Open Doodles (CC0). Font: Plus Jakarta Sans (OFL).
