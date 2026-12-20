import { readOptionalFile } from "./project-environment.mjs";

// act reads the original file itself. Reject extra keys and expansion syntax before it runs.
const setting = /^(TESTCONTAINERS_RYUK_DISABLED=(true|false)|TESTCONTAINERS_HOST_OVERRIDE=[a-zA-Z0-9.:-]+)$/;
try {
  const lines = readOptionalFile(new URL("../.env.act", import.meta.url))
    .split(/\r?\n/).map(line => line.trim()).filter(line => line && !line.startsWith("#"));
  if (!lines.length || !lines.every(line => setting.test(line))) {
    console.error("Configure .env.act with only TESTCONTAINERS_RYUK_DISABLED and TESTCONTAINERS_HOST_OVERRIDE.");
    process.exitCode = 1;
  }
} catch {
  console.error("Cannot read .env.act.");
  process.exitCode = 1;
}
