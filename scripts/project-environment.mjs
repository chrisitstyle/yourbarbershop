import { readFileSync } from "node:fs";
import { parseEnv } from "node:util";

const rootEnv = new URL("../.env", import.meta.url);

export function readOptionalFile(path) {
  try {
    return readFileSync(path, "utf8").replace(/^\uFEFF/, "");
  } catch (error) {
    if (error.code !== "ENOENT") throw error;
    return "";
  }
}

/** Select only requested settings. An explicit empty override must not fall back to the file. */
export function projectSettings(names) {
  const file = names.some(name => process.env[name] === undefined) ? parseEnv(readOptionalFile(rootEnv)) : {};
  return Object.fromEntries(names.map(name => [name, process.env[name] ?? file[name]]));
}
