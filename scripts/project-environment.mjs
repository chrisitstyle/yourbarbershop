import { readFileSync } from "node:fs";
import { parseEnv } from "node:util";

const rootEnv = new URL("../.env", import.meta.url);

/** Read only the requested settings. An explicit empty override must not fall back to the file. */
export function projectSettings(names) {
  let file = {};
  if (names.some(name => process.env[name] === undefined)) {
    try {
      file = parseEnv(readFileSync(rootEnv, "utf8"));
    } catch (error) {
      if (error.code !== "ENOENT") throw error;
    }
  }
  return Object.fromEntries(names.map(name => [name, process.env[name] ?? file[name]]));
}
