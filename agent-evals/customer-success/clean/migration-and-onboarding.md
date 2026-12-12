# Migration from Nexudus / Cobot

1. Admin uploads the CSV export.
2. Dry run: the importer validates every row and shows what will be created, updated, skipped or rejected, with reasons. Nothing is written.
3. Admin confirms; the importer writes the data. Re-running the same file changes nothing (idempotent, matched by external ID).
4. A report lists created records and rejected rows to fix.

Covered entities: members, companies, plans, active contracts, credit balances, upcoming bookings, unpaid invoices.

# Onboarding checklist for a new coworking
- Create locations and plans.
- Connect Stripe or Xendit.
- Invite staff (2FA required).
- Staff complete protocol training (five steps, acute-danger block, role boundaries, quiz); only then can they see wellbeing requests.
- Print the poster with the QR code.
- Review the referral map for the location.
