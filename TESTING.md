# Manual test checklist (run on a real device)
- [ ] Login via device code; token survives app restart; Log out clears it; re-login works
- [ ] Public repo upload; private repo upload
- [ ] Select multiple files; select a whole folder; nested folders keep their structure
- [ ] Re-upload same files → "Already up to date" skipped; changed file → conflict screen → Replace / Keep remote
- [ ] Upload to a new branch
- [ ] Change the branch on github.com during an upload → rebuilt on latest head; same file changed → conflict screen
- [ ] Airplane mode mid-upload → job waits, resumes when online; force-stop app → resumes on next launch
- [ ] File > 100 MB is rejected before upload; empty folder gets .gitkeep when enabled
