# Luo App Module Format (v1)

Claude Code can create an installable mini-app inside the Luo Apps launcher by placing a `luo.app.json` file in the selected project root.

## Manifest

```json
{
  "id": "focus-timer",
  "name": "Focus Timer",
  "version": "1.0.0",
  "entry": "index.html",
  "description": "A calm focus timer",
  "icon": "icon.png",
  "permissions": []
}
```

- `id`: 2–40 lowercase letters, digits or hyphens; stable across updates.
- `name`: 1–40 printable characters.
- `version`: semantic version.
- `entry`: must be `index.html`.
- `description`: optional, up to 240 characters.
- `icon`: optional local PNG, JPG or WebP path; displayed as the module launcher icon.
- `permissions`: must be an empty array in v1.

## Runtime contract

- The module is a self-contained, offline web app: HTML, CSS, JavaScript and local assets.
- Allowed file extensions: html, htm, css, js, json, svg, png, jpg, jpeg, webp, woff2 and txt.
- Maximum 300 files, 3 MB per file and 15 MB total installed content.
- No remote CDNs, external scripts, network APIs, service workers, iframes, native bridges or Android permissions.
- WebView JavaScript is enabled for the app itself, but file/content access is disabled. Only the module's appassets origin is served. External requests and navigation are blocked.
- Every module gets a distinct appassets origin, separating its cookies and DOM storage from other modules.
- A restrictive Content Security Policy is injected into the entry HTML and applied to HTML responses; workers and service workers are blocked.
- Modules run in a dedicated WebView activity with no JavaScript interface. This is an offline web runtime, not a native Android app runtime and not a security boundary equivalent to a separate OS process.

## Publish flow

1. Ask Claude Code to create the app and the manifest.
2. Review Claude's file changes in Luo Code.
3. Apply the reviewed changes to the selected SAF project folder.
4. Choose **Publish project as Luo App**.
5. Luo Apps validates the manifest and files, stages a private copy, and atomically replaces the previous module version.
6. The module appears as an icon in the Luo Apps launcher and opens in the isolated offline WebView.

For ordinary coding tasks, Claude must not create a module manifest unless the user asks for a launcher app.
