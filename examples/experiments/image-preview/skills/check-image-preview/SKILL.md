---
name: check-image-preview
description: Test one bundled synthetic image in threads-image-i1 only. No real publishing.
---
Use only threads-image-i1, never another connector or a filesystem tool.
For a visual test use threads_prepare_image once with the exact A/same.png
or B/same.png and optional unchanged text. Omit text if absent. Never generate
or substitute an image. Show the returned image, account, page, caption or
its absence and draft ID. If the image is unavailable, stop and say so.
Explain that real staging might re-encode the image, allow access by link
and leave a copy. This test sends nothing to Meta. Ask for explicit consent
to simulate this exact draft, then end the turn. Stop for preview-only requests.
Only after consent in a later message call threads_publish_image once with
that draftId alone. Edits require a new preview and consent. Never answer
forms, retry or claim a real post. Report the returned code.
