# Ridgelink web client

This folder is a static site for chats and radio settings. It talks to a Meshtastic® radio with Web Serial or Web Bluetooth in Chromium browsers.

Meshtastic® is a registered trademark of Meshtastic LLC. Meshtastic software components are released under various licenses, see GitHub for details. No warranty is provided - use at your own risk.

This project is not affiliated with or endorsed by the Meshtastic project.

The site is **not published**. Serve the `web/` folder locally to try it:

```bash
cd web
python3 -m http.server 8080
```

Then open `http://localhost:8080` in Chrome, Edge, or another Chromium browser.

## Hosting requirements

If this client is hosted later, it needs:

- A static HTTPS host. Web Serial and Web Bluetooth require a secure context. `localhost` is allowed for development; a public deployment must use HTTPS.
- No application server, database, or secret store. The browser talks to the radio directly.
- Chromium-based browsers. Firefox and Safari do not expose Web Serial or Web Bluetooth for this use.
- A user gesture before the serial or Bluetooth picker opens.
- Optional response headers: a conservative Content-Security-Policy, and no caching of `index.html` if you want faster updates.
- The same GPL-3.0 source offer and trademark notices that ship with the other Ridgelink clients.

Do not put API keys or signing material in this static bundle.

## Tests

```bash
cd web
node --test tests/protocol.test.mjs
```
