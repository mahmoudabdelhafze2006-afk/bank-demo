# Frontend

Plain **HTML + CSS + JavaScript** (`fetch`). No framework, no build step, no bundler: the three files
in `src/` are served as they are.

```
frontend/
├── src/index.html   # one page; the visible tabs depend on the logged-in role
├── src/app.js       # every API call, rendering, loading states, error messages
├── src/style.css
└── build.js         # optional: copy src/ into frontend/dist for a static host
```

## How it is served (normal case)

The Spring Boot backend serves `src/index.html`, `app.js` and `style.css` from its own origin, so
the page calls relative URLs (`/api/...`) and the `JSESSIONID` cookie is same-site. Nothing to
configure.

```bash
mvn -f backend/pom.xml -DskipTests package
java -jar backend/target/bank-demo-1.0.0.jar
# open http://localhost:8080
```

## Static copy on another host (optional)

```bash
API_BASE=https://your-backend-host node frontend/build.js      # -> frontend/dist
```

`frontend/dist` then contains a generated `config.js` with `window.__API_BASE`, and every request
goes to that backend. For the cookies to work across origins the backend needs

```
CORS_ORIGINS=https://your-static-host
SESSION_COOKIE_SAME_SITE=none        # HTTPS only
```

If the page is opened without a backend (for example from a static host with no `API_BASE`), it
shows a **"Backend not reachable"** panel instead of pretending to work. The interface never stores
money data in the browser: every balance it shows came from the backend, which read it from MySQL.

## What the interface guarantees

* Every button disables itself and shows progress while a request is in flight, so a slow database
  cannot look like "nothing happened" and invite a double submission.
* Money requests send an `Idempotency-Key`, so a retry cannot move money twice.
* After a money operation the affected tab reloads its balances **from the database**; the response
  itself never becomes the new "truth".
* HTTP 401 anywhere returns to the login screen with a clear message; 5xx errors from the backend
  say that the operation was rolled back and no money moved.
* All server strings are inserted with `textContent`, never `innerHTML` (XSS).
