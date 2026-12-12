# Import formats (REQ-MB-004)

Status: to be completed from real export samples provided by the pilot coworking. Column names of Nexudus
and Cobot exports are not public in a stable form, so they are not guessed here.

Until then the importer accepts the Kawan generic format (UTF-8, header row required):

| Column | Required | Maps to |
| --- | --- | --- |
| external_id | yes | external ID |
| full_name | yes | full name (1–120) |
| email | yes | email |
| phone | no | phone |
| company | no | company |

Fixtures: `backend/src/test/resources/import/` (added with the importer).
