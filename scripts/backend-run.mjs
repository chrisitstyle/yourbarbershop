import { spawnSync } from "node:child_process";
import { projectSettings, readOptionalFile } from "./project-environment.mjs";

const backend = new URL("../backend/", import.meta.url);
const secrets = [
  "JWT_SECRET_KEY", "MAIL_PASSWORD", "GOOGLE_CLIENT_SECRET", "GITHUB_CLIENT_SECRET",
  "GOOGLE_RECAPTCHA_SECRET", "STRIPE_SECRET_KEY", "STRIPE_WEBHOOK_SECRET", "PAYMENT_LINK_SECRET",
];

function fallbackSecrets() {
  // Spring reads the local file as .properties. Leave its values (including blanks) untouched.
  const local = readOptionalFile(new URL(".env", backend));
  const keys = new Set(Array.from(local.matchAll(/^[ \t]*([A-Z][A-Z0-9_]*)(?=[ \t:=]|$)/gm), match => match[1]));
  const missing = secrets.filter(name => process.env[name] === undefined && !keys.has(name));
  return projectSettings(missing);
}

try {
  if (process.env.NODE_DEBUG || process.env.NODE_DEBUG_NATIVE) {
    throw new Error("Disable child process tracing");
  }
  const result = spawnSync("sh", [
    "./gradlew", "bootRun",
    "--args=--spring.profiles.active=dev --spring.config.import=optional:file:.env[.properties]",
  ], {
    cwd: backend, env: { ...process.env, ...fallbackSecrets() }, stdio: "inherit",
  });
  if (result.error) throw result.error;
  process.exitCode = result.status ?? 1;
} catch {
  console.error("Cannot start the backend. Check the environment files, sh and the Gradle wrapper.");
  process.exitCode = 1;
}
