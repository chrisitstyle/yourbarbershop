import { spawnSync } from "node:child_process";
import { copyFileSync, existsSync, linkSync, mkdirSync, rmSync, writeFileSync } from "node:fs";
import { delimiter, join } from "node:path";

// Capture only argument names and environment comparisons. Never print the values.
const probe = String.raw`
const { readFileSync } = require("node:fs");
const { basename, join } = require("node:path");
const tool = basename(process.execPath, ".exe");
const gradle = tool === "node";
const root = gradle || tool === "pnpm" ? ".." : ".";
const { names, expected } = JSON.parse(readFileSync(join(root, "expected.json")));
const args = [basename(process.argv[1]), ...process.argv.slice(2)];
const wanted = expected[args.join(" ")] ?? expected.default;
const matches = names.filter(name => process.env[name] !== wanted[name]);
if (tool === "docker" && !process.env.ProgramW6432) matches.push("ProgramW6432");
console.log("PROBE " + JSON.stringify({ args, matches }));
`;

/** Check the real recipes in a disposable project. Even destructive Docker goals only reach local stubs. */
export function verifyMake({ root, work, env, fixture, marker, check }) {
  for (const dir of ["scripts", "backend", "frontend", "bin"]) mkdirSync(join(work, dir), { recursive: true });
  for (const file of ["Makefile", "scripts/backend-run.mjs", "scripts/project-environment.mjs",
    "scripts/check-act-env.mjs", "scripts/empty.env"]) {
    copyFileSync(join(root, file), join(work, file));
  }
  const bin = join(work, "bin");
  const suffix = process.platform === "win32" ? ".exe" : "";
  const node = join(bin, "node" + suffix);
  copyFileSync(process.execPath, node);
  const tools = ["act", "docker", "pnpm"];
  for (const tool of tools) linkSync(node, join(bin, tool + suffix));
  const pathKey = Object.keys(env).find(key => key.toUpperCase() === "PATH");
  const search = env[pathKey].split(delimiter).filter(Boolean);
  const makePath = search.map(dir => join(dir, "make" + suffix)).find(file => existsSync(file));
  check(makePath, "GNU Make not found");
  const paths = search.filter(dir =>
    !tools.some(tool => existsSync(join(dir, tool + suffix))));
  const sandbox = { ...env, ProgramW6432: bin, [pathKey]: [bin, ...paths].join(delimiter), DOCKER_CONTEXT: "yb-test-no-daemon" };
  const write = (file, text) => writeFileSync(join(work, file), text);
  for (const file of ["compose", "exec", "system", "push", "frontend/install", "frontend/run", "backend/probe.cjs"]) {
    write(file, probe);
  }
  write("backend/gradlew", '#!/bin/sh\nexec node probe.cjs "$@"\n');
  const app = { JWT_SECRET_KEY: marker + "jwt", MAIL_PASSWORD: marker + 'special # $HOME = "x"',
    STRIPE_SECRET_KEY: fixture.STRIPE_SECRET_KEY, VALKEY_HOST: "explicit" };
  const db = { MYSQL_DATABASE: "testdb", MYSQL_ROOT_PASSWORD: marker + "root" };
  const local = { MYSQL_USERNAME: "developer", MYSQL_PASSWORD: marker + "local" };
  const web = { VITE_API_URL: "https://public.invalid" };
  const tests = { TESTCONTAINERS_HOST_OVERRIDE: "host.docker.internal" };
  const sonar = { SONAR_DB_PASSWORD: marker + "database" };
  const tokens = { SONAR_BACKEND_TOKEN: marker + "back", SONAR_FRONTEND_TOKEN: marker + "front" };
  const inherited = {
    ...app, ...db, ...local, ...web, ...tests, ...sonar, ...tokens,
    VITE_UNKNOWN: marker + "vite", NEW_PRIVATE_SETTING: marker + "private",
    STRIPE_API_KEY: marker + "api", SONAR_TOKEN: marker + "wrong", FLYWAY_PASSWORD: marker + "flyway",
    SPRING_APPLICATION_JSON: marker + "spring", CRON_SECRET: marker + "cron",
  };
  const names = [...new Set([...Object.keys(inherited), ...Object.keys(fixture)])];

  function make(goals, expected = {}, extra = inherited, fail = false) {
    write("expected.json", JSON.stringify({ names, expected: { default: {}, ...expected } }));
    const result = spawnSync(makePath, goals.split(" "), {
      cwd: work, env: { ...sandbox, ...extra }, encoding: "utf8", windowsHide: true, timeout: 30000,
    });
    const detail = result.stderr?.match(/Error \d+|not found|ENOENT|MODULE_NOT_FOUND|bad option|is not recognized|SyntaxError|invalid option|Permission denied/)?.[0];
    check(!result.error && result.status === (fail ? 2 : 0), goals + " exit " + (result.error?.code ?? result.status) + " " + (detail ?? ""));
    const output = result.stdout + result.stderr;
    check(!output.includes(marker) && !output.includes(fixture.JWT_SECRET_KEY), goals + " leaked a value");
    const calls = [];
    for (const line of result.stdout.split(/\r?\n/)) {
      if (!line.startsWith("PROBE ")) continue;
      const { args, matches } = JSON.parse(line.slice(6));
      check(!matches.length, goals + " environment mismatch " + matches.join(", "));
      calls.push(args.join(" "));
    }
    return calls;
  }

  make("help");
  make("frontend-install");
  make("act-backend", {}, inherited, true);
  make("sonar-backend", {}, {}, true);
  make("sonar-frontend", {}, { SONAR_FRONTEND_TOKEN: "invalid!" }, true);
  make("-n help JWT_SECRET_KEY=invalid", {}, {}, true);
  make("-n help frontend-build NEW_PRIVATE_SETTING=invalid", {}, {}, true);
  write(".env.sonar", "SONAR_DB_PASSWORD=" + marker + "db\n");
  write(".env.act", "MYSQL_ROOT_PASSWORD=" + marker + "rejected\n");
  make("act-backend", {}, inherited, true);
  write(".env.act", "TESTCONTAINERS_RYUK_DISABLED=true\r\nTESTCONTAINERS_HOST_OVERRIDE=host.docker.internal\r\n");
  const dotenv = Object.entries(fixture).map(([key, value]) => key + "='" + value + "'").join("\r\n");
  write(".env", "\uFEFF" + dotenv + "\r\nTRAP:=$(error Make parsed the root file)\r\n");
  const stack = { ...app, ...db, ...web };
  const groups = [
    ["help down stop ps logs logs-live logs-backend logs-frontend logs-db logs-valkey db-shell valkey-shell clean clean-all frontend-install", {}],
    ["up up-nc up-v up-v-nc restart", stack],
    ["db-up", db], ["backend-up", { ...db, ...app }], ["frontend-up frontend-dev frontend-build", web],
    ["backend-test backend-build", tests],
    ["sonar-up sonar-down sonar-status sonar-logs", sonar],
    ["act-frontend act-backend act-security act-db", {}],
  ];
  for (const [goals, allowed] of groups) {
    for (const goal of goals.split(" ")) {
      const calls = make(goal, {
        default: allowed, "compose down": {}, "compose down -v": {}, "compose build --no-cache": {},
      });
      check(calls.length > 0 || goal === "help", "missing stub " + goal);
      if (goal === "up-nc") {
        check(calls.join("|") === "compose down|compose build --no-cache|compose up", "unexpected up-nc sequence");
      }
      if (goal.startsWith("act-")) {
        const input = goal === "act-backend" ? ".env.act" : "scripts/empty.env";
        for (const flag of ["--env-file", "--secret-file", "--var-file", "--input-file"]) {
          check(calls[0].includes(flag + " " + (flag === "--env-file" ? input : "scripts/empty.env")), goal + " " + flag);
        }
      }
      check(make("-n " + goal).length === 0, "dry run executed " + goal);
    }
  }
  console.log("PASS Make goals, dry runs, host filtering and explicit act inputs");

  const fallback = {
    PAYMENT_LINK_SECRET: fixture.PAYMENT_LINK_SECRET, GOOGLE_CLIENT_SECRET: fixture.GOOGLE_CLIENT_SECRET,
    GOOGLE_RECAPTCHA_SECRET: fixture.GOOGLE_RECAPTCHA_SECRET, GITHUB_CLIENT_SECRET: fixture.GITHUB_CLIENT_SECRET,
    STRIPE_WEBHOOK_SECRET: fixture.STRIPE_WEBHOOK_SECRET,
  };
  write("backend/.env", "MYSQL_USERNAME=local\nVALKEY_HOST=localhost\nJWT_SECRET_KEY=local\n" +
    "MAIL_PASSWORD=local # $ = value\nGOOGLE_CLIENT_SECRET=\nSTRIPE_SECRET_KEY=local\n");
  const { GOOGLE_CLIENT_SECRET, ...missing } = fallback;
  const [boot] = make("backend-run", { default: { ...missing, ...app, ...local, MYSQL_DATABASE: db.MYSQL_DATABASE } });
  check(boot.includes("--spring.profiles.active=dev") && boot.includes("optional:file:.env[.properties]"), "Spring import changed");
  make("backend-run", { default: missing }, {});
  rmSync(join(work, "backend/.env"));
  make("backend-run", { default: { ...fallback, JWT_SECRET_KEY: fixture.JWT_SECRET_KEY,
    MAIL_PASSWORD: fixture.MAIL_PASSWORD, STRIPE_SECRET_KEY: fixture.STRIPE_SECRET_KEY } }, {});
  make("-n backend-run");
  console.log("PASS backend-run precedence, empty local settings, missing secrets and special characters");

  const scans = {
    "probe.cjs sonar": { ...tests, SONAR_TOKEN: tokens.SONAR_BACKEND_TOKEN },
    "run sonar": { SONAR_TOKEN: tokens.SONAR_FRONTEND_TOKEN },
  };
  write(".env.sonar.tokens", "SONAR_BACKEND_TOKEN=fileBack\r\nSONAR_FRONTEND_TOKEN=fileFront\r\n");
  for (const goal of ["sonar-backend", "sonar-frontend", "sonar-all"]) {
    const calls = make(goal, scans);
    check(calls.length === (goal === "sonar-all" ? 3 : goal === "sonar-frontend" ? 2 : 1), "missing scan");
    check(make("-n " + goal).length === 0, "scanner ran during dry run");
  }
  make("sonar-all", { "probe.cjs sonar": { SONAR_TOKEN: "fileBack" }, "run sonar": { SONAR_TOKEN: "fileFront" } }, {});
  make("help frontend-build backend-test", { "run build": web, "probe.cjs test": tests });
  make("help sonar-backend", scans);
  console.log("PASS recursive Make, mixed goals, per-project Sonar tokens and credential-free coverage");
}
