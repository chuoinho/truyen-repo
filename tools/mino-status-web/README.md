# Mino Status Web

Local web checker for the `src/vi/minotruyen` extension.

## Run Web UI

```powershell
node tools\mino-status-web\server.js
```

Open:

```text
http://127.0.0.1:4177
```

Optional port:

```powershell
$env:PORT = "4180"
node tools\mino-status-web\server.js
```

## Run Once

```powershell
node tools\mino-status-web\server.js --once
```

Exit code is `0` when all Mino sources pass, `1` when any source fails.

## Checks

For `manga`, `comics`, and `hentai`, the tool checks:

- domain resolution from `minotruyen.pages.dev`
- book list API
- detail page
- chapter API
- read page encrypted payload
- AES decrypt of page data
- first image fetch
