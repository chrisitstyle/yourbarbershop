import { spawn, spawnSync } from "node:child_process";
import { constants } from "node:os";
import { join } from "node:path";
import { createInterface } from "node:readline";
import { stripVTControlCharacters } from "node:util";
import { projectSettings } from "./project-environment.mjs";

const defaultEndpoint = "http://localhost:8080/stripe/webhook";
const systemNames = [
  "PATH", "HOME", "USERPROFILE", "APPDATA", "LOCALAPPDATA", "SYSTEMROOT",
  "WINDIR", "PATHEXT", "TEMP", "TMP", "TMPDIR", "XDG_CONFIG_HOME",
];

function systemEnvironment() {
  return Object.fromEntries(Object.entries(process.env).filter(([name]) => systemNames.includes(name.toUpperCase())));
}

function localEndpoint(value) {
  const url = new URL(value);
  if (!["http:", "https:"].includes(url.protocol) ||
      !["localhost", "127.0.0.1", "[::1]"].includes(url.hostname) ||
      url.username || url.password || url.search || url.hash ||
      !/^\/[A-Za-z0-9._~/-]*$/.test(url.pathname) || /(?:[sr]k_(?:test|live)_|whsec_)/i.test(url.href)) {
    throw new Error();
  }
  return url.href;
}

// Wait for complete lines, including a final unterminated line, before removing ANSI and secrets.
function relay(input, output) {
  const lines = createInterface({ input, crlfDelay: Infinity });
  lines.on("line", line => {
    const safe = stripVTControlCharacters(line).replace(/(?:[sr]k_(?:test|live)_|whsec_)\S+/g, "[REDACTED]");
    output.write(safe + "\n");
  });
}

function runStripe(args, key) {
  const system = systemEnvironment();
  const child = spawn("stripe", args, {
    env: { ...system, STRIPE_API_KEY: key, NO_COLOR: "1" },
    stdio: ["ignore", "pipe", "pipe"],
    windowsHide: true,
  });
  relay(child.stdout, process.stdout);
  relay(child.stderr, process.stderr);

  let interrupted;
  function stop(signal) {
    if (!child.pid || child.exitCode !== null || child.signalCode !== null || interrupted) return;
    interrupted = signal;
    if (process.platform === "win32") {
      // Scoop may start Stripe via a shim. Stop only the process tree we launched.
      const taskkill = join(process.env.SystemRoot, "System32", "taskkill.exe");
      const result = spawnSync(taskkill, ["/PID", String(child.pid), "/T", "/F"], {
        env: system, stdio: "ignore", windowsHide: true,
      });
      if (result.status === 0) return;
    }
    child.kill(signal);
  }
  const interrupt = () => stop("SIGINT");
  const terminate = () => stop("SIGTERM");
  process.on("SIGINT", interrupt);
  process.on("SIGTERM", terminate);
  child.once("error", () => {
    console.error("Could not run Stripe CLI. Check the installation and PATH.");
    process.exitCode = 1;
  });
  child.once("close", (code, signal) => {
    process.off("SIGINT", interrupt);
    process.off("SIGTERM", terminate);
    const reason = interrupted ?? signal;
    process.exitCode ??= reason ? 128 + (constants.signals[reason] ?? 0) : code;
  });
}

function main() {
  // Node's child_process diagnostics can dump the complete spawn environment.
  if (process.env.NODE_DEBUG || process.env.NODE_DEBUG_NATIVE) {
    console.error("Disable Node debug output before starting Stripe CLI.");
    return 1;
  }
  const action = process.argv[2];
  if (process.argv.length !== 3 || !["listen", "trigger"].includes(action)) {
    console.error("Usage: node scripts/stripe-cli.mjs listen|trigger");
    return 1;
  }
  const names = ["STRIPE_SECRET_KEY"];
  if (action === "listen") names.push("STRIPE_FORWARD_URL");
  const settings = projectSettings(names);
  const key = settings.STRIPE_SECRET_KEY;
  if (!/^[sr]k_test_[A-Za-z0-9_-]+$/.test(key ?? "")) {
    console.error("Set STRIPE_SECRET_KEY to a Stripe test secret or restricted test key.");
    return 1;
  }
  const args = action === "listen"
    ? ["listen", "--forward-to", localEndpoint(settings.STRIPE_FORWARD_URL ?? defaultEndpoint), "--all-snapshot"]
    : ["trigger", "checkout.session.completed"];
  runStripe(args, key);
}

try {
  process.exitCode = main();
} catch {
  console.error("Cannot start Stripe CLI. Check the root .env and local STRIPE_FORWARD_URL.");
  process.exitCode = 1;
}
