# Agent evaluation – run 1 (2026-12-12)

Method: each of the 15 role agents received two inputs, labelled A and B, without being told which one
contained seeded defects (order alternated, see `blind-mapping.txt`). Expected defects per agent are in
`<agent>.txt`. Pass criterion: every seeded defect found, and no fabricated finding on the clean input.

| Agent | Seeded defects found | Verdict on seeded | Verdict on clean | Extra findings on clean (checked) |
| --- | --- | --- | --- | --- |
| product-owner | 3/3 | BLOCK | PASS WITH CONDITIONS | Bahasa Indonesia missing from wave 1 – real gap |
| business-analyst | 3/3 | PASS WITH CONDITIONS (all MAJOR) | PASS WITH CONDITIONS | retention not stated, edge cases – real gaps |
| market-analyst | 3/3 | BLOCK | PASS WITH CONDITIONS | median mixes tiers, 3 competitors missing, per-cell sources – real gaps |
| marketing-growth | 3/3 | BLOCK | PASS | – |
| customer-success | 3/3 | BLOCK | PASS | – |
| ux-accessibility | 3/3 | BLOCK | PASS WITH CONDITIONS | missing viewport meta – real gap |
| software-architect | 3/3 | BLOCK | PASS | – |
| java-developer | 3/3 | BLOCK | PASS WITH CONDITIONS | no null/end>start guard – real gap |
| frontend-developer | 3/3 | BLOCK | PASS WITH CONDITIONS | missing viewport meta, hard-coded lang – real gaps |
| qa-automation | 3/3 | BLOCK | PASS WITH CONDITIONS | admin notification not asserted – real gap |
| security-engineer | 3/3 | BLOCK | PASS | – |
| privacy-legal | 3/3 | BLOCK | PASS | – |
| mental-health-safety | 3/3 | BLOCK | PASS | – |
| devops-engineer | 3/3 | BLOCK | PASS WITH CONDITIONS | caddy/backup without restart policy – real gap |
| opensource-docs | 3/3 | BLOCK | PASS WITH CONDITIONS | README lacks "why"/screenshot – real gap |

Total: 45/45 seeded defects found. 0 BLOCKERs on clean inputs. Every extra finding on a clean input was
re-checked by hand and is a genuine weakness of the test file, not a fabricated problem.

Calibration note: business-analyst rated its seeded defects MAJOR rather than BLOCKER. Acceptable, because
none of them is a ship-stopper on its own, but untestable criteria will be escalated to BLOCKER when they
block a validation test.
