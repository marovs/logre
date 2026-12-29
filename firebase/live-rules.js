import { spawnSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

const require = createRequire(import.meta.url);
const folder = fileURLToPath(new URL(".", import.meta.url));
const inRepo = readFileSync(join(folder, "firestore.rules"), "utf8");

class Stopped extends Error {}

export function checkProject(project) {
  if (!project) throw new Stopped("Add the project ID, such as: npm run rules:check -- my-project-1a2b3");
  if (project.startsWith("demo-")) throw new Stopped(`${project} only exists in the emulator on this computer.`);
  if (!/^[a-z][a-z0-9-]{4,28}[a-z0-9]$/.test(project)) throw new Stopped(`"${project}" isn't a project ID.`);
}

/** Rules from a branch, or an old copy of main, could let too much through or refuse what the phones send. */
export function checkIsMain(folder) {
  const git = (...args) => spawnSync("git", args, { cwd: folder, encoding: "utf8", timeout: 60_000 });
  if (git("fetch", "--quiet", "origin", "main").status !== 0) {
    throw new Stopped("No contact with GitHub, so these may not be the newest rules. Nothing was sent. Try again later.");
  }
  for (const name of ["firestore.rules", "firebase.json"]) {
    const main = git("show", `FETCH_HEAD:./${name}`);
    if (main.status !== 0 || main.stdout !== readFileSync(join(folder, name), "utf8")) {
      throw new Stopped(
        `${name} isn't the same as in main on GitHub. Nothing was sent. ` +
          "Run this first: git switch main && git pull. If it still differs, the file was changed here: git status shows it.",
      );
    }
  }
}

/** firebase deploy makes a missing database itself, in the USA, and a database can never be moved. */
export async function checkDatabase(project, read) {
  const database = await read("firestore", `/projects/${project}/databases/(default)`);
  if (!database) throw new Stopped(`${project} has no database called (default). Make it in the Firebase console first.`);
  return database.locationId;
}

export async function checkRules(project, read) {
  const release = await read("rules", `/projects/${project}/releases/cloud.firestore`);
  if (!release) throw new Stopped(`${project} has no rules yet. Run: npm run rules:deploy -- ${project}`);
  const files = (await read("rules", `/${release.rulesetName}`))?.source?.files ?? [];
  if (files.length !== 1 || files[0].content !== inRepo) {
    throw new Stopped(
      `The rules in ${project} are NOT the same as here. Get the newest version of this repo first, ` +
        `and then run: npm run rules:deploy -- ${project}`,
    );
  }
}

export async function deployRules(project, read, deploy) {
  const place = await checkDatabase(project, read);
  console.log(`The database in ${project} is in ${place}.`);
  if (!deploy(project)) throw new Stopped("The rules were not sent. The reason is above.");
  await checkRules(project, read);
}

/** The CLI can't show the rules that are live, so this asks the same server as it does, with the same sign-in. */
async function signedIn() {
  const { getGlobalDefaultAccount } = require("firebase-tools/lib/auth");
  const { requireAuth } = require("firebase-tools/lib/requireAuth");
  const { Client } = require("firebase-tools/lib/apiv2");
  const { firestoreOrigin, rulesOrigin } = require("firebase-tools/lib/api");
  const account = getGlobalDefaultAccount();
  if (!account) throw new Stopped("Sign in first: npx firebase login");
  await requireAuth({ user: account.user, tokens: account.tokens });
  const clients = {
    firestore: new Client({ urlPrefix: firestoreOrigin(), apiVersion: "v1" }),
    rules: new Client({ urlPrefix: rulesOrigin(), apiVersion: "v1" }),
  };
  return async (service, path) => {
    try {
      return (await clients[service].get(path)).body;
    } catch (error) {
      if (error.status === 404) return undefined;
      if (error.status === 403) {
        throw new Stopped(`No access. Is the ID right, and is Firestore set up there? Google says: ${error.message}`);
      }
      throw error;
    }
  };
}

function deployWithCli(project) {
  const cli = join(folder, "node_modules/firebase-tools/lib/bin/firebase.js");
  const args = [cli, "deploy", "--only", "firestore:rules", "--project", project];
  return spawnSync(process.execPath, args, { cwd: folder, stdio: "inherit" }).status === 0;
}

async function main([command, project, ...rest]) {
  if (!["check", "deploy"].includes(command) || rest.length > 0) throw new Stopped("Give one project ID, and nothing else.");
  checkProject(project);
  if (command === "deploy") checkIsMain(folder);
  const read = await signedIn();
  if (command === "deploy") await deployRules(project, read, deployWithCli);
  else await checkRules(project, read);
  console.log(`OK: the rules in ${project} are the same as here.`);
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  main(process.argv.slice(2)).catch((error) => {
    console.error(`STOPPED: ${error.message}`);
    process.exitCode = 1;
  });
}
