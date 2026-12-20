import { spawnSync } from "node:child_process";
import { copyFileSync, existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { delimiter, join } from "node:path";

// A copy of Node named stripe runs the fixture's "listen" or "trigger" script.
// This also exercises native .exe lookup on Windows without a shell or a .cmd shim.
const stub = String.raw`
const { writeFileSync } = require("node:fs");
const { basename } = require("node:path");
const args = [basename(process.argv[1]), ...process.argv.slice(2)];
const key = process.env.STRIPE_API_KEY;
writeFileSync("invoked", String(process.pid));
const names = Object.keys(process.env);
const allowed = /^(PATH|HOME|USERPROFILE|APPDATA|LOCALAPPDATA|SYSTEMROOT|WINDIR|PATHEXT|TEMP|TMP|TMPDIR|XDG_CONFIG_HOME|STRIPE_API_KEY|NO_COLOR)$/i;
// libuv adds these Windows account and drive names even with an explicit env.
const windowsDefault = /^(HOMEDRIVE|HOMEPATH|LOGONSERVER|SYSTEMDRIVE|USERDOMAIN|USERNAME)$/i;
if (names.some(name => !allowed.test(name) &&
    !(process.platform === "win32" && windowsDefault.test(name)))) process.exit(41);
if (!key || args.some(arg => arg.includes(key))) process.exit(42);
console.log(JSON.stringify(args));
console.log(key === "sk_test_YB_PRIVATE_CANARY_stripe" ? "file-key" :
            key === "rk_test_YB_PRIVATE_CANARY_override" ? "override-key" : "unknown-key");
if (args[2]?.endsWith("/wait")) {
  setTimeout(() => process.exit(44), 12000);
} else {
  process.stdout.write("Ready! whs");
  process.stderr.write("echo " + key.slice(0, 3));
  setTimeout(() => {
    process.stdout.write("ec_\x1b[32mYB_PRIVATE_CANARY_");
    process.stderr.write(key.slice(3) + "\r\nwebhook whsec_YB_");
  }, 15);
  setTimeout(() => {
    process.stdout.write("signing\x1b[0m\nsecond " + key + "\n");
    process.stderr.write("PRIVATE_CANARY_signing");
    if (args[2]?.endsWith("/fail")) process.exitCode = 23;
  }, 35);
}
`;

/** Run the real Make recipes and launcher with synthetic inputs in an isolated directory. */
export function verifyStripeCli({ root, work, env, fixture, marker, check }) {
  mkdirSync(join(work, "scripts"), { recursive: true });
  for (const file of ["Makefile", "scripts/project-environment.mjs", "scripts/stripe-cli.mjs"]) {
    copyFileSync(join(root, file), join(work, file));
  }
  const executable = process.platform === "win32" ? "stripe.exe" : "stripe";
  const binary = join(work, executable);
  copyFileSync(process.execPath, binary);
  for (const action of ["listen", "trigger"]) writeFileSync(join(work, action), stub);

  const pathKey = Object.keys(env).find(name => name.toUpperCase() === "PATH");
  const tools = env[pathKey].split(delimiter).filter(dir => dir && !existsSync(join(dir, executable)));
  const sandbox = { ...env, [pathKey]: [work, ...tools].join(delimiter) };
  const dotenv = join(work, ".env");
  const invoked = join(work, "invoked");
  const key = fixture.STRIPE_SECRET_KEY;
  const override = "rk_test_" + marker + "override";
  const endpoint = "http://localhost:8080/stripe/webhook";
  const listen = url => ["listen", "--forward-to", url, "--all-snapshot"];
  const trigger = ["trigger", "checkout.session.completed"];
  const launcher = ["scripts/stripe-cli.mjs", "listen"];

  function execute(command, args, extra = {}, status = 0, called = true) {
    rmSync(invoked, { force: true });
    const result = spawnSync(command, args, {
      cwd: work, env: { ...sandbox, ...extra }, encoding: "utf8", windowsHide: true, timeout: 15000,
    });
    const label = command === "make" ? args.filter(arg => !arg.includes("=")).join(" ") : "launcher";
    check(!result.error, label + " did not complete");
    const output = result.stdout + result.stderr;
    check(!output.includes(marker) && !output.includes("whsec_") && !output.includes("--api-key"),
      label + " disclosed credentials or used a key argument");
    const reason = output.match(/Error \d+|Cannot start Stripe CLI|Could not run Stripe CLI|Set STRIPE_SECRET_KEY|Stripe targets parsed|not found|MODULE_NOT_FOUND/)?.[0] ?? "execution";
    check(result.status === status, label + " " + reason + " exit " + result.status + ", expected " + status);
    check(existsSync(invoked) === called, label + " unexpected stub execution state");
    return result;
  }

  function verifyOutput(result, args, source) {
    check(result.stdout.includes(JSON.stringify(args)), "Stripe CLI arguments changed");
    check(result.stdout.includes(source), "wrong Stripe credential selected");
    for (const output of [result.stdout, result.stderr]) {
      check((output.match(/\[REDACTED\]/g) ?? []).length === 2, "incomplete Stripe stream masking");
    }
  }

  const inherited = {
    SONAR_BACKEND_TOKEN: marker + "sonar", MYSQL_ROOT_PASSWORD: marker + "mysql",
    STRIPE_API_KEY: marker + "ambient", STRIPE_WEBHOOK_SECRET: marker + "webhook",
    NODE_DEBUG: "child_process", JWT_SECRET_KEY: marker + "jwt", UNRELATED_SETTING: marker + "unrelated",
  };
  writeFileSync(dotenv, [
    "STRIPE_SECRET_KEY='" + key + "' # synthetic",
    "MAIL_PASSWORD='synthetic # $ = spaces'",
    "MAKE_PARSE_TRAP:=$(error Stripe targets parsed .env as Make syntax)",
  ].join("\r\n"));
  for (const target of ["stripe-listen", "stripe-trigger"]) {
    const dryRun = execute("make", ["-n", target], { ...inherited, STRIPE_SECRET_KEY: override }, 0, false);
    check(dryRun.stdout.includes("scripts/stripe-cli.mjs"), "unexpected dry run");
  }
  execute("make", ["-n", "stripe-listen", "frontend-build"], inherited, 2, false);
  execute("make", ["-n", "stripe-trigger", "STRIPE_SECRET_KEY=invalid"], {}, 2, false);
  verifyOutput(execute("make", ["stripe-listen"], inherited), listen(endpoint), "file-key");
  verifyOutput(execute("make", ["help", "stripe-trigger"], inherited), trigger, "file-key");
  console.log("PASS Stripe Make isolation, dry runs, arguments and split stdout/stderr redaction");

  const custom = "http://127.0.0.1:8123/stripe/webhook";
  writeFileSync(dotenv, "STRIPE_SECRET_KEY=" + key + "\nSTRIPE_FORWARD_URL=\"" + custom + "\"\n");
  verifyOutput(execute("make", ["stripe-listen"]), listen(custom), "file-key");
  verifyOutput(execute("make", ["stripe-listen"], {
    STRIPE_SECRET_KEY: override, STRIPE_FORWARD_URL: endpoint,
  }), listen(endpoint), "override-key");
  for (const invalid of ["", "sk_live_", "rk_live_", "pk_test_", "sk_test_bad key", "invalid"]) {
    execute("make", ["stripe-trigger"], { STRIPE_SECRET_KEY: invalid && invalid + marker }, 2, false);
  }
  for (const url of ["https://example.invalid/hook", "http://user:pass@localhost/hook", "bad url",
    endpoint + "?token=" + marker, endpoint + "/" + key]) {
    execute("make", ["stripe-listen"], { STRIPE_FORWARD_URL: url }, 2, false);
  }
  writeFileSync(dotenv, "STRIPE_SECRET_KEY=sk_live_" + marker + "blocked\n");
  execute("make", ["stripe-listen"], {}, 2, false);
  rmSync(dotenv);
  execute(process.execPath, launcher, { STRIPE_SECRET_KEY: override, NODE_DEBUG: "child_process" }, 1, false);
  execute("make", ["stripe-listen"], { STRIPE_API_KEY: override }, 2, false);
  verifyOutput(execute("make", ["stripe-trigger"], { STRIPE_SECRET_KEY: override }), trigger, "override-key");
  console.log("PASS Stripe configuration precedence, missing and live keys, invalid forwarding targets");

  const settings = { STRIPE_SECRET_KEY: key, STRIPE_FORWARD_URL: endpoint + "/fail" };
  verifyOutput(execute(process.execPath, launcher, settings, 23), listen(settings.STRIPE_FORWARD_URL), "file-key");
  execute("make", ["stripe-listen"], settings, 2);
  // Windows cannot deliver POSIX signals with process.kill. Exercise Node's Ctrl+C handler directly.
  writeFileSync(join(work, "interrupt.mjs"), `
    import { existsSync } from "node:fs";
    const timer = setInterval(() => {
      if (!existsSync("invoked")) return;
      clearInterval(timer);
      if (process.platform === "win32") process.emit("SIGINT");
      else process.kill(process.pid, "SIGINT");
    }, 20);
  `);
  execute(process.execPath, ["--import", "./interrupt.mjs", ...launcher], {
    STRIPE_SECRET_KEY: key, STRIPE_FORWARD_URL: endpoint + "/wait",
  }, 130);
  const pid = Number(readFileSync(invoked, "utf8"));
  try {
    process.kill(pid, 0);
    check(false, "Stripe stub survived Ctrl+C");
  } catch (error) {
    if (error.code !== "ESRCH") throw error;
  }
  rmSync(binary);
  execute(process.execPath, launcher, { STRIPE_SECRET_KEY: key, [pathKey]: work }, 1, false);
  console.log("PASS Stripe exit codes, Ctrl+C and missing executable");
}
