# RGPV Notes – B.Tech 1st Year (Group A)

Mobile-first PWA: syllabus, notes (folder tree, diagrams), topic-wise solutions, search, bookmarks, PDF download (topic / unit / subject), Firebase email login, admin panel.

Live: https://lavlesh-vaishy.github.io/rgpv-notes/

## Adding / updating content (drop-in)
1. Put each subject file at `content/<code>.json` (e.g. `content/BT-101.json`) following the schema below.
2. List the codes in `content/index.json`, e.g. `["BT-101","BT-102","BT-103","BT-104","BT-105"]`.
3. Bump `VERSION` in `sw.js` (e.g. `rgpv-notes-v2`) so installed apps refresh their offline cache.

A code listed in index.json without a file shows as "jald aa raha hai" (coming soon).

### Subject JSON schema
```
{"code":"BT-101","name":"Engineering Chemistry","icon":"🧪",
 "syllabus":[{"unit":1,"title":"...","topics":["..."]}],
 "units":[{"unit":1,"title":"...","topics":[{"id":"bt101-u1-t1","title":"...","notes_html":"<h3>..</h3><figure><svg viewBox=..>..</svg><figcaption>..</figcaption></figure>","tricks":["..."],"solutions":[{"q":"...","a_html":"..."}]}]}]}
```

## Admin
Admins = verified accounts lavleshvaishy96@gmail.com, lavleshkumarvaishy396@gmail.com. Admin edits are stored in Firestore `edits/{topicId}` and override/add to the JSON content (fields: subject, unit, title, notes_html, tricks, solutions, deleted). Registered users are in `users/{uid}`.

Firebase project: `rgpv-notes-8bc2e` (Spark plan).
