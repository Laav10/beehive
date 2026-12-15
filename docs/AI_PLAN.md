# BeeHive AI build plan

BeeHive keeps inference and its search index on the phone. Collections hold references to originals. A category change never changes a cleanup decision, and only byte-identical extra copies can enter Delete automatically.

| Capability | Working foundation | Next step and acceptance check |
| --- | --- | --- |
| Duplicate | SHA-256 exact copies; difference-hash visual suggestions go to Review. | Check unseen Samsung photos and screenshots for false matches. Similar selfies must remain separate and never enter Delete automatically. |
| Semantic | Bundled ML Kit OCR, local FTS search, extracted dates, amounts and references. Selected PDFs are OCR'd page by page. | Bundle a small text-embedding model and tokenizer; combine vector results with FTS. A paraphrased query must find the right file offline and show its source. |
| Version | On-demand OCR text comparison shows changed lines. | Group likely revisions and compare selected PDF contents. Keep both revisions unless the user decides otherwise. |
| Adaptive | YuNet and SFace recognise locally enrolled people; corrections survive rescans. | Tune the provisional face threshold on unseen Samsung group photos, then use confirmed and rejected matches as local feedback. |
| Relational | Related Files connects collections, corrected categories, dates, booking references and email addresses, with an explanation for each match. | Materialise typed links in Room and suggest event or project collections from several independent signals. |
| Temporal | OCR extracts several date formats; past event dates can suggest Review. | Surface upcoming dates and let the user opt in to on-device reminders. A reminder must link to its original file. |

After retrieval quality and source references are dependable, add sensitive-document warnings and an offline assistant. The assistant must cite the files it used and must not send their contents to a server.

## Device check

Use the Samsung, not an emulator. Test a selected batch with a team photo, slide, ticket, receipt, exact copy and similar selfies. Find the receipt by visible text, correct one category, restart, and verify that the correction remains. Check PDF search, related-file explanations and visual Review suggestions. Confirm that only the exact extra copy is automatically queued for Delete.
