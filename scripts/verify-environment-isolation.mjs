import { execFileSync, spawn } from "node:child_process";
import { randomUUID } from "node:crypto";
import { copyFileSync, existsSync, lstatSync, mkdirSync, mkdtempSync, readdirSync, rmSync, writeFileSync } from "node:fs";
import { createConnection } from "node:net";
import { tmpdir } from "node:os";
import { dirname, join, resolve } from "node:path";
import { setTimeout as sleep } from "node:timers/promises";
import { verifyMake } from "./verify-make.mjs";
import { verifyStripeCli } from "./verify-stripe-cli.mjs";

const mode = process.argv[2] ?? "--all";
if (!["--artifacts", "--static", "--runtime", "--make", "--stripe", "--all"].includes(mode)) {
  console.error("Usage: node scripts/verify-environment-isolation.mjs [--artifacts|--static|--runtime|--make|--stripe|--all]");
  process.exit(2);
}

// Git Bash's GNU tar interprets Windows drive letters as remote archive hosts.
const tarExecutable = process.platform === "win32" ? join(process.env.SystemRoot, "System32", "tar.exe") : "tar";
const root = resolve(import.meta.dirname, "..");
const dumpName = "yourbarbershop_dump.sql";
const dumpPath = join("backend", "dev", "database", dumpName);
const project = "ybcheck-" + randomUUID();
const temp = mkdtempSync(join(tmpdir(), "ybcheck-"));
const work = join(temp, "project");
const ports = { backend: 8080, database: 3306, frontend: 3000, valkey: 6379 };
const services = Object.keys(ports);
const loopback = "127.0.0.1";
const images = ["frontend", "backend"].map(name => project + "-" + name);
const marker = "YB_PRIVATE_CANARY_";
const jwt = Buffer.from(marker + "synthetic_signing_material").toString("base64");
const frontend = {
  VITE_SUPABASE_PROJECTURL: "https://yb-public.invalid",
  VITE_SUPABASE_PUBLICAPIKEY: "yb_public_client",
  VITE_SUPABASE_CDNURL: "https://yb-cdn.invalid/",
  VITE_API_URL: "http://backend:8080",
  VITE_RECAPTCHA_SITE_KEY: "yb_public_site",
};
const database = { MYSQL_DATABASE: "yb_test", MYSQL_ROOT_PASSWORD: marker + "db" };
const required = {
  SPRING_DATASOURCE_USERNAME: "root",
  SPRING_DATASOURCE_PASSWORD: database.MYSQL_ROOT_PASSWORD,
  JWT_SECRET_KEY: jwt,
  MAIL_USERNAME: "synthetic@example.invalid",
  MAIL_PASSWORD: marker + 'smtp # $LITERAL = "quoted"',
  GOOGLE_CLIENT_ID: "synthetic-google",
  GOOGLE_CLIENT_SECRET: marker + "google",
  GITHUB_CLIENT_ID: "synthetic-github",
  GITHUB_CLIENT_SECRET: marker + "github",
  GOOGLE_RECAPTCHA_SECRET: marker + "recaptcha",
  STRIPE_SECRET_KEY: "sk_test_" + marker + "stripe",
  STRIPE_WEBHOOK_SECRET: "whsec_" + marker + "webhook",
  PAYMENT_LINK_SECRET: marker + "synthetic_link_signing_material",
};
const optional = {
  JWT_EXPIRATION_HOURS: "9", JWT_ACCESS_EXPIRATION_MINUTES: "13",
  REFRESH_TOKEN_DAYS: "12", REFRESH_COOKIE_SECURE: "false", REFRESH_COOKIE_SAME_SITE: "Lax",
  FRONTEND_URL: "http://localhost:3000", STRIPE_SUCCESS_URL: "http://localhost:3000/success",
  STRIPE_CANCEL_URL: "http://localhost:3000/cancel", PAYMENT_LINK_URL: "http://localhost:3000/link",
  PAYMENT_LINK_VALIDITY_HOURS: "18", CHECKOUT_RECONCILIATION_ENABLED: "false",
  CHECKOUT_RECONCILIATION_INTERVAL: "3m", CHECKOUT_HOLD: "19m", CHECKOUT_BATCH_SIZE: "23",
  CHECKOUT_MAX_ATTEMPTS: "4", CHECKOUT_RETRY_DELAY: "3m", CHECKOUT_INTERVENTION_TIME: "2h",
  REFUND_RECONCILIATION_ENABLED: "false", CALENDAR_SSE_ENABLED: "false",
};
const backend = {
  ...required, SPRING_DATASOURCE_URL: "jdbc:mysql://database:3306/yb_test",
  SPRING_PROFILES_ACTIVE: "dev", SPRING_JPA_HIBERNATE_DDL_AUTO: "none",
  VALKEY_HOST: "valkey", VALKEY_PORT: "6379", CALENDAR_SSE_ENABLED: "true",
};
const forbidden = {
  NEW_PRIVATE_SETTING: marker + "unknown", VITE_NOT_ALLOWED: marker + "extra",
  SONAR_TOKEN: marker + "sonar", SONAR_BACKEND_TOKEN: marker + "backend",
  SONAR_FRONTEND_TOKEN: marker + "frontend", SONAR_DB_PASSWORD: marker + "postgres",
  SPRING_PROFILES_ACTIVE: "prod", SPRING_JPA_HIBERNATE_DDL_AUTO: "validate",
  STRIPE_FORWARD_URL: "http://localhost:8080/stripe/webhook",
  PUBLIC_BACKEND_URL: "https://prod.invalid", STRIPE_ALLOW_TEST_KEYS: "true",
  FORWARD_HEADERS_STRATEGY: "native", TRUSTED_PROXY_CIDRS: "192.0.2.10/32",
};
const fixture = { ...frontend, ...database, ...required, ...forbidden };
const expected = { frontend, backend, database, valkey: {} };

// Never inherit project variables or Compose overrides from the invoking shell.
const env = Object.fromEntries(Object.entries(process.env).filter(([key]) =>
  /^(PATH|HOME|USERPROFILE|SYSTEMROOT|COMSPEC|PATHEXT|TEMP|TMP|APPDATA|LOCALAPPDATA|PROGRAMDATA|PROGRAMFILES|PROGRAMW6432|WINDIR|XDG_RUNTIME_DIR)$/i.test(key)));
let step = "initialization";
class IsolationError extends Error {}

function check(condition, message) {
  if (!condition) throw new IsolationError(message);
}

function run(command, args, options = {}) {
  return execFileSync(command, args, {
    cwd: work, env, windowsHide: true, encoding: "utf8", stdio: "pipe",
    maxBuffer: 48 * 1024 * 1024, ...options,
  });
}
const docker = (...args) => run("docker", args);
const files = ["-f", "docker-compose.yml"];
const compose = (...args) => docker("compose", "-p", project, ...files, ...args);
const model = () => JSON.parse(compose("config", "--format", "json"));

function writeFixture(values) {
  const lines = Object.entries(values).map(([name, value]) => name + "='" + value + "'");
  writeFileSync(join(work, ".env"), lines.join("\n") + "\n");
}

function checkEnvironment(service, actual, wanted) {
  // Compose renders unresolved keys as null and escapes dollars in exported JSON.
  for (const [name, value] of Object.entries(wanted)) {
    check(actual[name] === value, service + " missing or incorrect " + name);
  }
  for (const [name, value] of Object.entries(actual)) {
    check(value === null || Object.hasOwn(wanted, name), service + " unexpected " + name);
  }
}

function checkModel(snapshot, wanted) {
  check(Object.keys(snapshot.services).sort().join() === services.join(), "unexpected services");
  for (const service of services) {
    const values = snapshot.services[service].environment ?? {};
    const decoded = Object.fromEntries(Object.entries(values).map(([k, v]) => [k, v?.replaceAll("$$", "$") ?? null]));
    checkEnvironment(service, decoded, wanted[service]);
  }
}

function checkConfiguration() {
  step = "Compose without .env or backend settings";
  const config = model();
  check(!config.services.backend.environment.JWT_SECRET_KEY, "unexpected JWT default");
  for (const name of ["database", "valkey"]) {
    const service = config.services[name];
    const [binding] = service.ports ?? [];
    check(service.ports?.length === 1 && binding.host_ip === loopback && binding.protocol === "tcp" &&
      binding.target === ports[name] && Number(binding.published) === ports[name], name + " must publish only on IPv4 loopback");
    check(service.healthcheck?.test?.length && config.services.backend.depends_on[name]?.condition === "service_healthy",
      name + " must gate backend startup on health");
    console.log("PASS Compose " + name + " " + binding.host_ip + ":" + binding.published + " -> " + binding.target);
  }
  writeFixture(database);
  compose("config", "--quiet");
  step = "Compose root .env and optional defaults";
  writeFixture(fixture);
  checkModel(model(), expected);
  step = "Compose optional settings and shell precedence";
  writeFixture({ ...fixture, ...optional, MAIL_PASSWORD: "", VITE_API_URL: "" });
  const overrides = { VALKEY_HOST: "override", SPRING_DATASOURCE_URL: "jdbc:mysql://database:3306/override" };
  Object.assign(env, overrides, { VITE_API_URL: "https://override.invalid" });
  checkModel(model(), {
    ...expected, frontend: { ...frontend, VITE_API_URL: env.VITE_API_URL },
    backend: { ...backend, ...optional, ...overrides, MAIL_PASSWORD: "" },
  });
  for (const key of [...Object.keys(overrides), "VITE_API_URL"]) delete env[key];
  writeFixture(fixture);
  console.log("PASS Compose allowlists, missing, empty, optional, special characters and overrides");
}

// Run after a clean jar and bootJar build. Inspect entry names without extracting any data.
function checkArtifacts() {
  step = "Gradle resources and JARs";
  const build = join(root, "backend/build");
  const resources = readdirSync(join(build, "resources/main"), { recursive: true });
  check(resources.includes("application.properties"), "missing processed resources");
  check(!resources.some(file => file.endsWith(dumpName)), "archive in processed resources");
  let executable = false;
  const jars = readdirSync(join(build, "libs")).filter(name => name.endsWith(".jar"));
  for (const name of jars) {
    const file = join(build, "libs", name);
    const entries = process.platform === "win32"
      ? run(tarExecutable, ["-tf", file])
      : run("jar", ["tf", file]);
    check(!entries.includes(dumpName), "archive in JAR");
    if (entries.includes("BOOT-INF/classes/application.properties")) executable = true;
  }
  check(executable, "no executable bootJar found");
  console.log("PASS processed resources and " + jars.length + " JARs including bootJar");
}

function checkArchiveLocation() {
  check(lstatSync(join(root, dumpPath)).isFile(), "missing development archive");
  const files = readdirSync(join(root, "backend/src/main/resources"), { recursive: true });
  check(!files.some(file => file.endsWith(dumpName)), "archive in runtime resources");
}

function copyInputs() {
  const sources = run("git", ["ls-files", "-z", "--", "backend/src", "backend/gradle",
    "backend/gradlew", "backend/gradlew.bat", "backend/build.gradle", "backend/settings.gradle",
    "frontend", "DockerFileBackend", "DockerFileFrontend", ".dockerignore", "dockerize"], { cwd: root });
  for (const file of sources.split("\0").filter(Boolean)) {
    // The index can still contain files removed from the working tree.
    if (!existsSync(join(root, file))) continue;
    check(!file.endsWith(dumpName), "archive in build inputs");
    check(lstatSync(join(root, file)).isFile(), "unexpected build input type");
    mkdirSync(dirname(join(work, file)), { recursive: true });
    copyFileSync(join(root, file), join(work, file));
  }
}

function isolateStack() {
  step = "resource isolation";
  const host = docker("context", "inspect", "--format", "{{.Endpoints.docker.Host}}").trim();
  check(/^(unix|npipe):/.test(host), "local Docker socket required");
  // Docker does not publish ports on internal-only networks. Keep both app processes offline.
  const infrastructure = ["database", "valkey"];
  const override = services.map(name => [
    "  " + name + ":", "    container_name: !reset null",
    ...(infrastructure.includes(name) ? ["    networks: [host-checks]"] : []),
    '    ports: !override ["' + loopback + '::' + ports[name] + '"]',
  ].join("\n"));
  writeFileSync(join(work, "test.yml"), [
    "services:", ...override, "networks:", "  app-network:", "    internal: true", "  host-checks:", "    driver: bridge", "",
  ].join("\n"));
  files.push("-f", "test.yml");
  const config = model();
  checkModel(config, expected);
  check(config.services.database.image === "mysql:8.0" && config.services.valkey.image === "valkey/valkey:8.0-alpine",
    "unexpected infrastructure image");
  check(config.name === project && !config.secrets && !config.configs, "unexpected project configuration");
  for (const resource of [...Object.values(config.networks), ...Object.values(config.volumes)]) {
    check(!resource.external && resource.name.startsWith(project + "_"), "unsafe resource");
  }
  check(config.networks["app-network"].internal, "external network");
  for (const [name, service] of Object.entries(config.services)) {
    check(!service.container_name && !service.network_mode && !service.privileged && !service.volumes_from, "unsafe container");
    const networks = infrastructure.includes(name) ? "app-network,host-checks" : "app-network";
    check(Object.keys(service.networks).sort().join() === networks, "unexpected service network");
    check(service.ports?.length === 1 && service.ports.every(p =>
      p.host_ip === loopback && !p.published && p.target === ports[name] && p.protocol === "tcp"), "unsafe port");
    check((service.volumes ?? []).every(v => v.type === "volume" && Object.hasOwn(config.volumes, v.source)), "unsafe mount");
    if (name === "frontend" || name === "backend") {
      check(!service.image && !service.build.args && !service.build.secrets &&
        resolve(service.build.context) === work, "unsafe image build");
    }
  }
  checkNoResources();
}

function checkNoResources() {
  for (const kind of ["container", "network", "volume", "image"]) {
    check(!docker(kind, "ls", kind === "container" ? "-aq" : "-q", "--filter", "label=com.docker.compose.project=" + project).trim(), "project resource exists");
  }
}

const probes = [".env", ".env.local", ".env.sonar", ".env.sonar.tokens", ".env.act", ".npmrc",
  ".netrc", ".secrets", ".vars", ".input", "gradle.properties", "gradle-local.properties",
  "private.pem", "private.key", "private.p12", ".scannerwork/report-task.txt"];

function checkContext() {
  step = "Docker build context";
  const paths = [dumpPath];
  mkdirSync(dirname(join(work, dumpPath)), { recursive: true });
  writeFileSync(join(work, dumpPath), "-- " + marker + "synthetic_dump\n");
  for (const directory of ["", "frontend", "backend", "backend/src/main/resources"]) {
    for (const probe of probes) {
      const file = join(directory, probe);
      paths.push(file);
      if (file === ".env") continue;
      mkdirSync(dirname(join(work, file)), { recursive: true });
      writeFileSync(join(work, file), marker + "file");
    }
  }
  const output = join(temp, "context");
  run("docker", ["build", "-f", "-", "--output", "type=local,dest=" + output, "."],
    { input: "FROM scratch\nCOPY . /\n" });
  check(existsSync(join(output, "frontend/package.json")), "missing build input");
  for (const file of paths) check(!existsSync(join(output, file)), "private file in build context");
  console.log("PASS build context excludes synthetic private files");
}

function checkContent(data) {
  check(!data.includes(marker) && !data.includes(jwt), "private marker detected");
}

// Stream decompressed file contents, including files deleted by a subsequent layer.
async function checkLayer(file) {
  check(!run(tarExecutable, ["-tf", file]).includes(dumpName), "archive path in image layer");
  const tar = spawn(tarExecutable, ["-xOf", file], { env, windowsHide: true, stdio: ["ignore", "pipe", "ignore"] });
  const result = new Promise((resolve, reject) => {
    tar.once("error", reject);
    tar.once("close", resolve);
  });
  let tail = Buffer.alloc(0);
  for await (const chunk of tar.stdout) {
    const data = Buffer.concat([tail, chunk]);
    checkContent(data);
    // ZIP entry names remain visible inside a packaged JAR.
    check(!data.includes(dumpName), "archive in image layer contents");
    tail = data.subarray(-jwt.length);
  }
  check(await result === 0, "cannot inspect layer");
}

async function checkImages() {
  const seen = new Set();
  for (const image of images) {
    step = "image metadata and layers " + image.split("-").at(-1);
    checkContent(docker("image", "inspect", "--format", "{{json .Config}}", image));
    checkContent(docker("history", "--no-trunc", "--format", "{{.CreatedBy}}", image));
    const archive = join(temp, "image.tar");
    docker("image", "save", "-o", archive, image);
    const [manifest] = JSON.parse(run(tarExecutable, ["-xOf", archive, "manifest.json"]));
    check(manifest.Layers.length > 0, "no image layers");
    const layers = manifest.Layers.filter(file => !seen.has(file));
    run(tarExecutable, ["-xf", archive, "-C", temp, ...layers]);
    for (const file of layers) {
      await checkLayer(join(temp, file));
      seen.add(file);
    }
    console.log("PASS " + step);
  }
}

const inside = (service, ...args) => compose("exec", "-T", service, ...args);
function environment(entries) {
  // Docker retains bare names as unset instructions. Only NAME=value is an assignment.
  return Object.fromEntries(entries.filter(line => line.includes("=")).map(line => {
    const index = line.indexOf("=");
    return [line.slice(0, index), line.slice(index + 1)];
  }));
}

// Check the MySQL protocol greeting and Valkey PONG through the actual host bindings.
// The DEV backend separately exercises authenticated JDBC, Flyway and the cache over Docker DNS.
async function checkHostConnection(service, container) {
  const published = Object.entries(container.NetworkSettings.Ports).filter(([, bindings]) => bindings?.length);
  check(published.length === 1 && published[0][0] === ports[service] + "/tcp", service + " unexpected port");
  const bindings = published[0][1];
  const port = Number(bindings[0].HostPort);
  check(bindings.length === 1 && bindings[0].HostIp === loopback && port > 0 && !Object.values(ports).includes(port),
    service + " unsafe host binding");

  const socket = createConnection({ host: loopback, port });
  socket.setTimeout(5000, () => socket.destroy(new IsolationError(service + " host timeout")));
  try {
    if (service === "valkey") socket.write("PING\r\n");
    let response = Buffer.alloc(0);
    for await (const chunk of socket) {
      response = Buffer.concat([response, chunk]);
      if (response.length >= 7) break;
    }
    const valid = service === "database" ? response[3] === 0 && response[4] === 10 :
      response.toString() === "+PONG\r\n";
    check(valid, service + " invalid host response");
    console.log("PASS host " + service + " " + loopback + ":" + port + " -> " + ports[service]);
  } finally {
    socket.destroy();
  }
}

async function checkContainers() {
  for (const service of services) {
    step = "runtime " + service;
    const id = compose("ps", "-q", service).trim();
    check(/^[a-f0-9]{12,64}$/.test(id), "missing isolated container");
    const [container] = JSON.parse(docker("container", "inspect", id));
    check(container.Config.Labels["com.docker.compose.project"] === project, "wrong container");
    const defaults = environment(JSON.parse(docker("image", "inspect", "--format", "{{json .Config.Env}}", container.Image)));
    const actual = environment(container.Config.Env);
    checkEnvironment(service, actual, { ...defaults, ...expected[service] });
    const processEnv = environment(inside(service, "env", "-0").split("\0").filter(Boolean));
    for (const [name, value] of Object.entries(expected[service])) {
      check(processEnv[name] === value, "runtime mismatch " + name);
    }
    for (const name of new Set([...Object.keys(fixture), ...Object.keys(backend), ...Object.keys(optional)])) {
      if (!Object.hasOwn(expected[service], name)) {
        check(!Object.hasOwn(processEnv, name), "unexpected runtime variable " + name);
      }
    }
    check(container.Mounts.every(m => m.Type === "volume" && m.Name.startsWith(project + "_")), "unexpected mount");
    if (service === "database" || service === "valkey") {
      check(container.State.Health?.Status === "healthy", "healthcheck failed");
      await checkHostConnection(service, container);
    } else {
      const location = service === "frontend" ? "/frontend" : "/app";
      inside(service, "sh", "-ec", 'for file do test ! -e "$file"; done', "check", ...probes.map(p => location + "/" + p));
    }
    console.log("PASS " + step);
  }
}

function checkDevMigrations() {
  const migrations = ["migration", "dev-migration"].flatMap(dir =>
    readdirSync(join(work, "backend/src/main/resources/db", dir)).filter(name => name.endsWith(".sql")));
  const query = "SELECT script FROM flyway_schema_history WHERE success = 1; " +
    "SELECT EXISTS(SELECT 1 FROM offer) AND EXISTS(SELECT 1 FROM user_order) " +
    "AND EXISTS(SELECT 1 FROM guest_order) AND EXISTS(SELECT 1 FROM payment);";
  const rows = inside("database", "bash", "-ec",
    'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot -NB "$MYSQL_DATABASE" -e "$1"', "check", query)
    .trim().split(/\r?\n/);
  check(rows.pop() === "1", "missing DEV sample data");
  check(migrations.length > 0 && migrations.every(name => rows.includes(name)), "missing Flyway migration");
  console.log("PASS " + migrations.length + " Flyway migrations and DEV sample data");
}

async function checkConnections() {
  step = "frontend, trusted origin, backend, database and cache";
  const request = `
    const response = await fetch(process.env.VITE_API_URL + "/offers", {
      headers: { Origin: "http://localhost:3000" }, signal: AbortSignal.timeout(5000)
    });
    if (!response.ok || response.headers.get("access-control-allow-origin") !== "http://localhost:3000"
        || !Array.isArray(await response.json())) process.exit(1);
    const page = await fetch("http://127.0.0.1:3000/");
    if (!page.ok) process.exit(1);
  `;
  for (let attempt = 0; ; attempt++) {
    try {
      inside("frontend", "node", "--input-type=module", "-e", request);
      break;
    } catch {
      if (attempt >= 60 || !compose("ps", "-q", "backend").trim()) throw new IsolationError("DEV did not become ready");
      await sleep(2000);
    }
  }
  checkDevMigrations();
  check(inside("valkey", "valkey-cli", "--scan", "--pattern", "offers*").trim(), "missing cached offers");
  checkContent(compose("logs", "--no-color"));
  console.log("PASS " + step + ", startup logs");
}

function checkPartialConfiguration() {
  step = "infrastructure without backend credentials";
  writeFixture(database);
  compose("ps", "-q");
  compose("up", "-d", "--wait", "--wait-timeout", "180", "database", "valkey");
  console.log("PASS " + step);

  step = "fail-fast on empty SMTP password";
  writeFixture({ ...fixture, MAIL_PASSWORD: "" });
  try {
    run("docker", ["compose", "-p", project, ...files, "run", "--rm", "--no-deps", "-T", "backend"],
      { timeout: 90000 });
    throw new IsolationError("backend accepted empty credential");
  } catch (error) {
    const output = String(error.stdout) + String(error.stderr);
    checkContent(output);
    check(error.status === 1 && output.includes("Missing credential. Configure spring.mail.password"),
      "expected startup rejection missing");
  }
  writeFixture(fixture);
  console.log("PASS " + step);
}

function checkBundle() {
  step = "Vite production build and source maps";
  checkContent(inside("frontend", "pnpm", "exec", "vite", "build", "--sourcemap"));
  const bundle = inside("frontend", "node", "--input-type=module", "-e", `
    import { readdirSync, readFileSync } from "node:fs";
    const files = readdirSync("build", { recursive: true }).filter(f => /\\.(js|html|map|css)$/.test(f));
    if (!files.some(f => f.endsWith(".map"))) process.exit(1);
    for (const file of files) process.stdout.write(readFileSync("build/" + file));
  `);
  checkContent(bundle);
  const javascript = inside("frontend", "sh", "-ec", "cat build/assets/*.js");
  for (const [name, value] of Object.entries(frontend)) {
    check(javascript.includes(value), "missing public value " + name);
  }
  console.log("PASS " + step);
}

async function runtime() {
  copyInputs();
  isolateStack();
  checkContext();
  try {
    step = "Docker builds";
    compose("build");
    console.log("PASS " + step);
    await checkImages();
    checkPartialConfiguration();
    step = "isolated DEV startup";
    compose("up", "-d", "--no-build", "--wait", "--wait-timeout", "180");
    await checkContainers();
    await checkConnections();
    checkBundle();
  } finally {
    writeFixture(database);
    compose("down", "--rmi", "local");
    const volumes = docker("volume", "ls", "-q", "--filter", "label=com.docker.compose.project=" + project);
    const expectedVolumes = Object.values(model().volumes).map(volume => volume.name);
    for (const name of volumes.trim().split(/\r?\n/).filter(Boolean)) {
      check(name.startsWith(project + "_") && expectedVolumes.includes(name), "unexpected test volume");
      docker("volume", "rm", name);
    }
    checkNoResources();
    console.log("PASS isolated cleanup");
  }
}

try {
  if (mode === "--make" || mode === "--all") {
    step = "Make environment";
    verifyMake({ root, work: join(temp, "make"), env, fixture, marker, check });
  }
  if (mode === "--stripe" || mode === "--all") {
    step = "Stripe CLI";
    verifyStripeCli({ root, work: join(temp, "stripe"), env, fixture, marker, check });
  }
  if (mode !== "--stripe" && mode !== "--make") {
    mkdirSync(work);
    checkArchiveLocation();
    if (mode === "--artifacts") checkArtifacts();
  }
  if (["--all", "--runtime", "--static"].includes(mode)) {
    copyFileSync(join(root, "docker-compose.yml"), join(work, "docker-compose.yml"));
    checkConfiguration();
    if (mode !== "--static") await runtime();
  }
} catch (error) {
  // Never emit command output, expanded config, environment values or stack traces.
  console.error("FAIL " + step + " (" + project + ")", error instanceof IsolationError ? error.message : "command failed");
  process.exitCode = 1;
} finally {
  rmSync(temp, { recursive: true, force: true });
}
