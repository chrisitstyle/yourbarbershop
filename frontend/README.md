# YourBarbershop frontend

The frontend uses React 19, Vite, pnpm, Vitest with React Testing Library, and ESLint. Use Node.js 24 and pnpm 12.29.0 (see `package.json`). The local SonarScanner for NPM requires Node.js 22.12.0 or newer.

## Setup

Run these commands from `frontend/` in Git Bash or a POSIX shell.

```bash
cp -n .env_example .env
pnpm install --frozen-lockfile
```

Configure the public API, Supabase and reCAPTCHA settings in `.env` as described in the [project README](../README.md). Vite exposes `VITE_*` values to browser code. Keep secrets out of these variables.

Both `pnpm start` and `pnpm run dev` listen on [localhost:3000](http://localhost:3000) by default. To allow access from other devices on a trusted network, run `pnpm run dev --host 0.0.0.0` explicitly. The Docker image supplies this flag inside the container so the published port and HMR work from the host. Vite reads the development port from `vite.config.mjs` in both environments.

## Build and test

| Command | Result |
| --- | --- |
| `pnpm run build` | Create the production bundle in `build/`. |
| `pnpm run lint` | Run ESLint. |
| `pnpm test` | Start Vitest in watch mode locally. |
| `pnpm run test:run` | Run all tests once. |
| `pnpm run test:coverage` | Run the suite with V8 coverage and write text, HTML and LCOV reports. |

Open `coverage/index.html` to inspect coverage. The report includes untested JS and JSX sources. Test files, test helpers and the Vitest setup file are excluded from coverage.

## Date and Time Handling

- Keep `visitDate` and `orderDate` as local calendar fields. Submit visits as `YYYY-MM-DDTHH:mm:ss` without an offset. Local sorting preserves fractional seconds. Searches still match the original ISO text.
- The booking form compares slots with the device clock expressed in `Europe/Warsaw`. It refreshes on minute boundaries and visibility changes and checks again on submission. An expired selection stays visible until the customer chooses another slot. Administrative edits allow historical dates. The backend decides whether the slot is available.
- Use the UI language for formatting and the Warsaw zone for displaying instants. Audit logs include the offset at each event to distinguish repeated hours. The payment countdown uses `holdUntil - serverTime` and elapsed monotonic time, including across clock changes.

Run the time-related tests from `frontend/` in separate processes. The test suite checks the actual time zone inside the Vitest worker against `EXPECTED_TZ`.

```bash
for zone in UTC Europe/Warsaw America/New_York Asia/Tokyo; do
  TZ="$zone" EXPECTED_TZ="$zone" pnpm run test:run undefined || exit 1
done
```

In PowerShell, restore the original process environment after the run.

```powershell
$previousZone = $env:TZ
$previousExpected = $env:EXPECTED_TZ
try {
    foreach ($zone in 'UTC', 'Europe/Warsaw', 'America/New_York', 'Asia/Tokyo') {
        $env:TZ = $zone
        $env:EXPECTED_TZ = $zone
        pnpm.cmd run test:run undefined
        if ($LASTEXITCODE -ne 0) { throw "Vitest failed in $zone" }
    }
} finally {
    $env:TZ = $previousZone
    $env:EXPECTED_TZ = $previousExpected
}
```

## SonarQube

Follow the [local SonarQube setup](../README.md#local-sonarqube) and run `make sonar-frontend` from the repository root. Make generates coverage and provides the frontend token to the local scanner. No global scanner installation is needed.

For direct use from `frontend/`, provide `SONAR_FRONTEND_TOKEN` through a secure shell environment. The pnpm scripts do not load the repository's token file.

- With a current `coverage/lcov.info`, use `SONAR_TOKEN="$SONAR_FRONTEND_TOKEN" pnpm run sonar` to scan without rerunning tests.
- `pnpm run sonar:full` runs coverage and then scans. It requires `SONAR_TOKEN` in the process environment for the entire script. Prefer the Make target to keep the scanner credential out of Vitest.

Both scans wait for the Quality Gate. Builds, lint and tests work independently of the server.
