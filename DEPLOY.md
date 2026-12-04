# Deployment (permanent public URL)

This application is a **stateful Java server + database**, so it needs a host that runs a
long-lived container and gives the database a disk. GitHub Pages / Vercel cannot run it
(no JVM, read-only filesystem) — see "Static hosting" at the bottom.

Two URLs must never be confused:

| | URL |
|---|---|
| **GitHub repository** | https://github.com/mahmoudabdelhafze2006-afk/bank-demo |
| **GitHub Pages** (static landing page only) | https://mahmoudabdelhafze2006-afk.github.io/bank-demo/ |
| **The running application** | e.g. `https://bank-demo-xxxx.onrender.com` or `http://localhost:8080` |

---

## Option A — Render (a `render.yaml` blueprint is included)

1. <https://render.com> → **New** → **Web Service** → connect the repository.
2. Render reads `Dockerfile` (multi-stage build of `backend/`) and `render.yaml`.
3. Health check path: `/actuator/health`. First build ≈ 3 minutes.

### Keeping the data

The container's own filesystem is **throw-away on every deploy**. Pick one:

* **Render Disk** (paid): mount a disk at `/app/data`. `render.yaml` already sets
  `DB_PATH=/app/data/bank_system`, so the database then lives on that disk and survives redeploys.
* **Managed MySQL**: remove `SPRING_PROFILES_ACTIVE`/`DB_PATH` from the service and set

  | Key | Value |
  |---|---|
  | `DB_URL` | `jdbc:mysql://<host>:3306/bank_system?useSSL=true&serverTimezone=UTC` |
  | `DB_USERNAME` | from the provider |
  | `DB_PASSWORD` | from the provider (set it in the Render dashboard, never in the repo) |

  Import `database/mysql/bank_system_sample.sql` into that MySQL once.

Free instances sleep after ~15 minutes without traffic; the first request afterwards takes ~30 s.

## Option B — Fly.io

```bash
fly launch --no-deploy          # accepts the existing Dockerfile
fly volumes create bankdata --size 1
# in fly.toml: [mounts] source = "bankdata", destination = "/app/data"
fly secrets set SPRING_PROFILES_ACTIVE=prod DB_PATH=/app/data/bank_system
fly deploy
```

## Option C — any Docker host

```bash
docker build -t bank-demo .
docker run -d -p 8080:8080 -v bankdata:/app/data -e JAVA_OPTS=-XX:MaxRAMPercentage=75 bank-demo
```

`docker-entrypoint.sh` creates the database and loads the sample data **only when the file does not
exist yet**, so restarts never reset balances.

## Static hosting (GitHub Pages)

`docs/index.html` is published to the existing Pages URL on every push to `main`
(`.github/workflows/pages.yml`). It is a **landing page that explains how to run the application**,
not the application itself: it cannot log in, cannot show balances and cannot save anything.

If you want the *interface* on a static host, build a copy that points at a deployed backend:

```bash
API_BASE=https://your-backend-host node frontend/build.js   # -> frontend/dist
```

and set on the backend:

```
CORS_ORIGINS=https://your-static-host
SESSION_COOKIE_SAME_SITE=none      # HTTPS only
```

Both origins must be HTTPS for cross-site cookies to be accepted by browsers.

## Before deploying a new version

1. `mvn -f backend/pom.xml -DskipTests package` succeeds.
2. `BASE=http://localhost:8080 python3 tests/persistence_test.py` passes locally (or the
   `build-and-test` workflow is green — it runs the same tests against MySQL and H2).
3. Only then merge `feature/project-fixes-and-integration` into `main`.
