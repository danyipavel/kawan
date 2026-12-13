# Matara – produktová specifikace (v1, 2026-12-13)

Toto je **závazný zdroj pravdy** pro celý tým i pro všechny agenty v `.claude/agents/`.
Kde se cokoli jiného v repu (požadavky Kawan, `docs/requirements/wave1.md`, backend) liší od tohoto dokumentu, platí tento dokument.
Změny pravidel schvaluje jen Pavel (vlastník produktu).

Zdroje: case study Wellbeing for digital nomads (Notice / Support / Hand on, 30 intervenčních karet, 5 kroků protokolu, reflexní kartičky),
business analýza „Matara pro nomády“ (https://claude.ai/artifact/95sYdrDpaHc9Hsz943Huer),
wireframy (https://claude.ai/artifact/MTmursqkoQAb3YKKzx7Mmb, sekce „Hlavní tok“).

## 1. Co je Matara

Matara je bezplatný webový průvodce (PWA) pro digitální nomády po celém světě.
Člověk naskenuje QR kód, krátce odpoví, jestli je všechno v pohodě a s čím chce pomoct,
a Matara mu hned ukáže, co zkusit, kam jít a jaké má další možnosti v jeho městě.
Pod tím je otevřená, komunitně ověřená mapa místní pomoci v angličtině.

**Matara není:** systém pro správu coworkingu (projekt Kawan je ukončený), terapie, diagnostika, krizová intervence ani sociální síť.

## 2. Produktová pravidla (P-pravidla)

Každý návrh, obrazovka, text i kód se kontroluje proti těmto pravidlům. Porušení je nález.

| ID | Pravidlo |
|---|---|
| P1 | **Globální a vázané jen na město.** Nomádské rozhraní nikdy nezmiňuje konkrétní coworking, coliving ani podnik. Kontext uživatele je jen město (např. „Canggu, Bali“). |
| P2 | **QR může viset kdekoli** (coworking, coliving, kavárna, hostel, letiště). QR nese jen město a anonymní kód zdroje pro statistiku dosahu; uživateli se zdroj neukazuje. |
| P3 | **Hlavní tok = check-in → doporučení.** Vstup po QR je otázka „Je všechno v pohodě?“, ne katalog. Viz kap. 3. |
| P4 | **Krize na jedno klepnutí odkudkoli.** Záchranný kruh v horní liště na každé nomádské obrazovce + volba „Potřebuju pomoc hned“ v check-inu. Krizová obrazovka: místní tísňové číslo, nonstop nemocnice, krizová linka s jazykem a hodinami. Bez reklamy, partnerů, přihlášení a cookies. Funguje offline pro naposledy otevřené město. |
| P5 | **Žádná diagnóza.** Check-in se ptá na téma, ne na symptomy. Žádné skóre, škály, štítky („deprese“, „rizikový“), volný text ani klinické sliby. |
| P6 | **Anonymně, bez účtu, nic citlivého na serveru.** Odpovědi z check-inu zůstávají v prohlížeči. Server zná jen agregované počty (téma, město, den) bez identifikátorů. |
| P7 | **Každý výsledek má stejnou kostru:** Co zkusit hned (1 malý krok) → Kam jít (1 nejlepší shoda s akcí) → 2 další možnosti → odkaz na přehled města. |
| P8 | **Doporučení řadí jen kvalita:** ověřeno, mluví anglicky, dostupnost brzy, cena, vzdálenost. Placené umístění neexistuje. Partnerské odkazy jsou vždy označené „Partner“ a nikdy nejsou na krizové obrazovce. |
| P9 | **Ověřování:** jen licencovaní odborníci a registrovaná zařízení, u každého kontaktu datum a role ověřovatele, kontrola druhým člověkem, starší než 6 měsíců = varování. |
| P10 | **Neověřené město nikdy nenechá člověka bez pomoci:** národní tísňové číslo, Find A Helpline, online terapie, jasně označeno „toto město zatím neověřeno“. |
| P11 | **Nomád nikdy neplatí Mataře.** Platí organizace kolem něj (kap. 6). |
| P12 | **Vizuál:** schválený styl z obrazovky „04 Domů“ (podklad #f6f6f8, bílé karty r24–32, nadpisy 600 dvoubarevně černá/#6b6e76, žlutý akcent #ffd84a, černé pilulkové CTA, Phosphor ikony v kruzích, Open Doodles). **Žádné stíny palem, žádné červené bannery, žádné glass efekty, žádné zástupné texty v hranatých závorkách.** Max 3–4 bloky na obrazovku. **Čitelnost pro všechny:** každý text má kontrast aspoň 4,5:1 (WCAG AA), sekundární text #55585f, nikdy světle šedá (#a3a6ad a světlejší je zakázaná pro text). |
| P13 | **Tón:** krátké, klidné, lidské věty. Hledání pomoci je normální. Žádný strach, statistiky sebevražd ani „léčí/zabraňuje vyhoření“. |

## 3. Hlavní tok (nomád)

```
QR (kdekoli) ─▶ C1 „Je všechno v pohodě?“
                 ├─ „Jo, jen se rozhlížím“ ─▶ 04 Domů města (přehled)
                 ├─ „Úplně ne“ ─▶ C2 „S čím chceš pomoct?“ (téma + osobně/online/jedno)
                 │                  └─▶ C3 Výsledek podle tématu
                 └─ „Potřebuju pomoc hned“ ─▶ 02 Krize
```

Témata v C2 a co ukáže C3:

| Téma | Co zkusit hned | Kam jít (nejlepší shoda) | Další možnosti |
|---|---|---|---|
| Stres a vyhoření | 10 minut venku bez notebooku | psycholog/psycholožka se zaměřením na stres | online terapie (Partner), reflexní kartičky |
| Samota | napsat někomu blízkému | setkání nomádů ve městě (zdarma, „není to terapie“) | psycholog, online terapie |
| Úzkost a panika | 1 minuta pomalého dýchání (4/6) | psycholog na úzkosti s nejbližším volnem | online terapie ještě dnes, krizová linka nonstop |
| Spánek | hodinu před spaním bez obrazovky | **nejdřív praktický lékař** (vyloučit tělesnou příčinu) | psycholog, reflexní kartičky |
| Vztahy | sepsat si, co chci říct | psycholog i pro páry | online pro páry (Partner), setkání |
| Nevím přesně | reflexní kartičky, 5 otázek, 3 min | 20min úvodní rozhovor s psychologem | online terapie, setkání |

Volba „online“ v C2 prohodí pořadí: nejlepší shoda je online služba, místní kontakt jde do alternativ.
„Co zkusit hned“ jsou vždy kroky z 30 intervenčních karet case study, schválené agentem mental-health-safety.

## 4. User stories

### Nomád
| ID | Story | Akceptace | Prio | Obrazovky |
|---|---|---|---|---|
| U1 | Jako nomád, který ze zvědavosti naskenuje QR, chci jednou otázkou říct, jak na tom jsem, abych nemusel nic hledat. | 3 volby (rozhlížím / úplně ne / pomoc hned); bez účtu; „Anonymně, nic neukládáme“ viditelně | MVP | C1 |
| U2 | Jako nomád, kterému není dobře, chci vybrat téma a formu, abych dostal pomoc na míru. | 6 témat, osobně/online/jedno; zpět a přeskočit; ukazatel kroku | MVP | C2 |
| U3 | Jako nomád chci po check-inu vidět jednu jasnou věc, kterou udělat, a kam jít. | Kostra P7; akce „Objednat“ vede na kontakt nebo rezervaci poskytovatele | MVP | C3a–f |
| U4 | Jako nomád, který se jen rozhlíží, chci přehled pomoci v městě. | Město, počet ověřených míst, otevřeno teď, krize na 1 klepnutí | MVP | 04 |
| U5 | Jako nomád chci filtrovat pomoc (angličtina, cena, osobně/online, otevřeno). | Pilulky, výsledek bez načítání, cena v místní měně i USD | MVP | 05 |
| U6 | Jako nomád chci u kontaktu vidět, kdo a kdy ho ověřil, licenci, cenu a jak objednat. | P9 | MVP | 06 |
| U7 | Jako nomád chci srovnat online terapie. | Cena, jazyky, model platby, „Partner“ označení | MVP | 07 |
| U8 | Jako nomád chci vědět, co mi proplatí pojistka a jak o to požádat. | Pojišťovna + tarif, limity, postup, zdroj a datum | MVP | 08, 09 |
| U9 | Jako nomád chci nahlásit chybu nebo navrhnout kontakt bez účtu. | Bez osobních údajů, jde do fronty ověřovatelů | MVP | 11 |
| U10 | Jako nomád chci, aby se mi Matara ozvala, jestli se podařilo objednat. | Dobrovolné; připomínka přes PWA notifikaci nebo e-mail; nic dalšího se neukládá | Brzy | R1 |
| U11 | Jako nomád chci po návštěvě říct „Jak to šlo?“, aby ostatní věděli, že kontakt funguje. | 1 klepnutí (pomohlo / nepomohlo / nefunguje kontakt); jde do ověřování | Brzy | R2 |
| U12 | Jako nomád, který se přestěhuje, chci hned vidět pomoc v novém městě. | Změna města v PWA; offline krizová karta se stáhne | Brzy | R3 |
| U13 | Jako nomád chci jednou týdně krátký check-in jen pro sebe. | Uloženo jen v telefonu; reflexní kartičky; nikdy skóre | Později | R4 |

### Krize
| ID | Story | Akceptace | Prio | Obrazovky |
|---|---|---|---|---|
| K1 | Jako nomád v akutní krizi chci z jakékoli obrazovky jedním klepnutím vidět tísňové číslo a nonstop nemocnici. | P4: záchranný kruh v horní liště všude, volání přes `tel:`, offline | MVP | 02 |
| K2 | Jako kamarád člověka v ohrožení chci krátký postup, co dělat teď. | Max. 5 kroků, tlačítko volat u kroků | MVP | 03 |
| K3 | Jako nomád v krizi chci u linky vidět jazyk a jestli je dostupná teď. | Jazyk, hodiny, „otevřeno teď“ podle místního času | MVP | 02 |
| K4 | Jako nomád v neověřeném městě chci i tak dostat pomoc. | P10 | MVP | 02 |

### Staff a ambasadoři
| ID | Story | Prio |
|---|---|---|
| S1 | Jako kdokoli s prostorem pro nomády (coworking, coliving, kavárna) chci zdarma vytisknout QR plakát pro svoje město. | MVP |
| S2 | Jako staff chci protokol v 5 krocích (notice, check in, listen, hand off, stay open) v telefonu. | MVP |
| S3 | Jako coworking chci placené školení staffu a certifikát. | MVP |
| A1–A4 | Ambasador: přidat se, ověřovací fronta, ověřit kontakt (P9), moje město a setkání. | MVP |
| P1–P4 | Partner: podporovatelé a pravidla, report dosahu (jen agregace), otevřená data a embed. | Později |

## 5. Retence (proč se člověk vrátí)

Bez účtu a bez citlivých dat (P6):
1. **Matara na ploše (PWA)** s offline krizovou kartou města a uloženými kontakty (jen v zařízení).
2. **„Ozvu se ti za 3 dny?“** dobrovolná připomínka po doporučení (U10).
3. **„Jak to šlo?“** zpětná vazba po návštěvě, která zároveň ověřuje data (U11).
4. **Nové město**: nomádi se stěhují v průměru po 6,4 týdne; Matara ukáže pomoc v novém městě (U12).
5. **Setkání nomádů** pořádaná ambasadory.
6. **Týdenní check-in** s reflexními kartičkami, uložený jen v telefonu (U13).

## 6. Byznys (kdo platí)

Nomád nikdy (P11). Příjmy podle business analýzy:
- **Pojišťovny**: firemní podporovatel nebo provize za odkaz v sekci Pojistka; nikdy na krizové obrazovce.
- **Online terapie**: partnerské odkazy ve výsledcích, vždy označené „Partner“, nikdy placené pořadí.
- **Coworkingy a colivingy**: QR balíček zdarma; placené školení staffu podle protokolu a certifikát (prodávají i certifikovaní ambasadoři, Matara bere licenci).
- **Vestavěná pomoc (embed/licence)** pro partnerské aplikace, až po pokrytí ~10 měst.
- **Dary a granty** na otevřená data.

## 7. Metriky

Skeny QR → start check-inu → výsledek → klik na „Objednat/Kontakt“ (hlavní metrika) · návrat do 7 dnů · počet „Jak to šlo?“ · ověřené kontakty na město · průměrné stáří ověření · počet měst a ambasadorů.
Vše jen agregovaně, bez identifikátorů (P6).

## 8. Mimo rozsah

Rezervace místností, členství, fakturace, CRM, check-in do budovy a další funkce coworkingového systému (projekt Kawan). Kód v `backend/` je pozůstatek Kawanu a pro Mataru se nepoužívá, dokud o tom Pavel nerozhodne.

## 9. Otevřené otázky pro Pavla

1. Jazyk UI: angličtina jako výchozí, čeština a indonéština jako další? (wireframy jsou zatím česky)
2. Připomínka U10: PWA notifikace, e-mail, nebo obojí?
3. Jak objednat u nejlepší shody: odkaz na rezervační systém poskytovatele, WhatsApp, nebo telefon?
