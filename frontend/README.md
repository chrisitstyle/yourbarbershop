# YourBarbershop frontend

The frontend uses React 19, Vite, pnpm, Vitest with React Testing Library, and ESLint. Use Node.js 24 and pnpm 12.29.0 (see `package.json`). The local SonarScanner for NPM requires Node.js 22.12.0 or newer.

## Setup

Run these commands from `frontend/` in Git Bash or a POSIX shell.

```bash
cp -n .env_example .env
pnpm install --frozen-lockfile
```

Configure the public API, Supabase and reCAPTCHA settings in `.env` as described in the [project README](../README.md). Vite exposes `VITE_*` values to browser code. Keep secrets out of these variables. Run `pnpm start` and open [localhost:3000](http://localhost:3000). Use `pnpm run dev` to listen on network interfaces.

## Build and test

| Command | Result |
| --- | --- |
| `pnpm run build` | Create the production bundle in `build/`. |
| `pnpm run lint` | Run ESLint. |
| `pnpm test` | Start Vitest in watch mode locally. |
| `pnpm run test:run` | Run all tests once. |
| `pnpm run test:coverage` | Run the suite with V8 coverage and write text, HTML and LCOV reports. |

Open `coverage/index.html` to inspect coverage. The report includes untested JS and JSX sources. Test files, test helpers and the Vitest setup file are excluded from coverage.

## SonarQube

Follow the [local SonarQube setup](../README.md#local-sonarqube) and run `make sonar-frontend` from the repository root. Make generates coverage and provides the frontend token to the local scanner. No global scanner installation is needed.

For direct use from `frontend/`, provide `SONAR_FRONTEND_TOKEN` through a secure shell environment. The pnpm scripts do not load the repository's token file.

- With a current `coverage/lcov.info`, use `SONAR_TOKEN="$SONAR_FRONTEND_TOKEN" pnpm run sonar` to scan without rerunning tests.
- `pnpm run sonar:full` runs coverage and then scans. It requires `SONAR_TOKEN` in the process environment for the entire script. Prefer the Make target to keep the scanner credential out of Vitest.

Both scans wait for the Quality Gate. Builds, lint and tests work independently of the server.
