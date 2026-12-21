# YourBarbershop frontend

The frontend uses React 19, Vite, pnpm, Vitest with React Testing Library, and ESLint. Use Node.js 24 and pnpm 12.29.0 (see `package.json`). The local SonarScanner for NPM requires Node.js 22.12.0 or newer.

## Setup

Run these commands from `frontend/` in Git Bash or a POSIX shell.

```bash
cp -n .env_example .env
pnpm install --frozen-lockfile
```

Configure the public API, Supabase and reCAPTCHA settings in `.env` as described in the [project README](../README.md). Vite exposes `VITE_*` values to browser code. Keep secrets out of these variables. Only use a public Supabase client key. Never put a service role key, a signing secret or a server credential in a Vite setting.

Local Vite reads `frontend/.env`. The root Make targets `frontend-dev` and `frontend-build` pass only the five public project overrides from the shell. They do not load the root `.env`. If you previously relied on that file, configure the public values in `frontend/.env`. `make frontend-install` passes no application settings. Docker Compose resolves the same five names from the root `.env` or exported shell variables and passes them to the running Vite server. The image build excludes local environment files. The browser uses `VITE_API_URL` for the backend and `VITE_RECAPTCHA_SITE_KEY` for reCAPTCHA. Gallery access uses `VITE_SUPABASE_PROJECTURL`, `VITE_SUPABASE_PUBLICAPIKEY` and `VITE_SUPABASE_CDNURL`. Keep the server-side settings for `api/keepalive.js` in the function's deployment environment.

Vite embeds public settings during a production build. Rebuild after changing them. For the Docker development server, recreate the frontend container after changing its environment. When adding a public setting, update both templates, the Compose frontend allowlist and the [isolation check](../README.md#verify-container-isolation). Run `node scripts/verify-environment-isolation.mjs --all` from the repository root to verify the bundle and source maps using synthetic inputs.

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

Follow the [local SonarQube setup](../README.md#local-sonarqube) and run `make sonar-frontend` from the repository root. Make runs Vitest coverage without scanner credentials, then passes only the selected frontend token as `SONAR_TOKEN` to the local scanner. No global scanner installation is needed.

For direct use from `frontend/`, provide `SONAR_FRONTEND_TOKEN` through a secure shell environment. The pnpm scripts do not load the repository's token file.

- With a current `coverage/lcov.info`, use `SONAR_TOKEN="$SONAR_FRONTEND_TOKEN" pnpm run sonar` to scan without rerunning tests.
- `pnpm run sonar:full` runs coverage and then scans. It requires `SONAR_TOKEN` in the process environment for the entire script. Prefer the Make target to keep the scanner credential out of Vitest.

Both scans wait for the Quality Gate. Builds, lint and tests work independently of the server.

## Offer timing

The catalogue, booking form and profile display service minutes. The profile uses the booked snapshot.
Customers and administrators share `GET /offers` and the `["offers"]` query key.
The API returns both times. Only administrator views display the buffer and total occupancy.
Both offer forms require an explicit duration (5–180 minutes) and a technical buffer (0–30, initially zero)
in five-minute increments. Total occupancy is the sum of both inputs. Administrative order tables use the
historical values. These fields do not change the appointment picker or salon opening hours.


### Live appointment availability

The shared guest/customer BookingForm uses service, Warsaw date, then time. The public
`GET /appointments/availability?offerId=...&date=...` response supplies every start and its
availability; the client does not calculate service/buffer occupancy or opening hours.
`useAppointmentAvailability` keys requests by `["appointmentAvailability", offerId, date]`,
passes AbortSignal, polls every 60 seconds in an active tab and refreshes on visibility/focus
and reconnection. Parameter changes clear the selection. Elapsed and unavailable times are
blocked, with live status messages and keyboard-operable Bootstrap buttons.

Submitting rechecks availability. A lost booking response retains the idempotency key and
allows retrying the identical payload even if its own reservation now occupies the time.
Choosing another service/date/time resets the attempt. Only HTTP 409 with
`APPOINTMENT_SLOT_TAKEN` clears the time and refreshes availability. Successful bookings
invalidate availability for that day across all services before checkout redirection.
An unavailable backend blocks booking; static demonstration content remains available.
