import assert from "node:assert/strict";
import { execFile, execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { createServer } from "node:http";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { after, before, beforeEach, test } from "node:test";
import { fileURLToPath } from "node:url";
import { checkIsMain, checkProject, deployRules } from "./live-rules.js";

const PROJECT = "made-up-project";
const DATABASE = `/v1/projects/${PROJECT}/databases/(default)`;
const RELEASE = `/v1/projects/${PROJECT}/releases/cloud.firestore`;
const RULESET = `projects/${PROJECT}/rulesets/one`;
const rules = readFileSync(new URL("firestore.rules", import.meta.url), "utf8");
const live = (content) => ({
  [RELEASE]: { rulesetName: RULESET },
  [`/v1/${RULESET}`]: { source: { files: [{ name: "firestore.rules", content }] } },
});

let answers, server, home;

before(async () => {
  server = createServer((request, response) => {
    const answer = answers[decodeURIComponent(request.url)];
    const status = answer === undefined ? 404 : (answer.status ?? 200);
    response.writeHead(status, { "content-type": "application/json" });
    response.end(JSON.stringify(status === 200 ? answer : { error: { code: status, message: "No" } }));
  });
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  home = mkdtempSync(join(tmpdir(), "logre-rules-"));
  mkdirSync(join(home, "configstore"));
  const tokens = { access_token: "made-up", refresh_token: "made-up", expires_at: Date.now() + 3_600_000 };
  writeFileSync(
    join(home, "configstore/firebase-tools.json"),
    JSON.stringify({ user: { email: "nobody@example.com" }, tokens }),
  );
});
after(() => {
  server.close();
  rmSync(home, { recursive: true });
});
beforeEach(() => (answers = {}));

const run = (...args) =>
  new Promise((resolve) => {
    const origin = `http://127.0.0.1:${server.address().port}`;
    const { PATH } = process.env;
    const env = { PATH, HOME: home, XDG_CONFIG_HOME: home, FIREBASE_RULES_URL: origin, FIRESTORE_URL: origin };
    const script = fileURLToPath(new URL("./live-rules.js", import.meta.url));
    execFile(process.execPath, [script, ...args], { env }, (error, out, problems) =>
      resolve({ code: error?.code ?? 0, text: out + problems }),
    );
  });

test("the same rules are fine", async () => {
  answers = live(rules);
  assert.deepEqual(await run("check", PROJECT), {
    code: 0,
    text: `OK: the rules in ${PROJECT} are the same as here.\n`,
  });
});

test("any difference stops, and so do no rules", async () => {
  for (const [content, says] of [[`${rules}\n`, "NOT the same"], [rules.replace("'active'", "'removed'"), "NOT the same"]]) {
    answers = live(content);
    const { code, text } = await run("check", PROJECT);
    assert.equal(code, 1);
    assert.match(text, new RegExp(says));
  }
  answers = {};
  const { code, text } = await run("check", PROJECT);
  assert.equal(code, 1);
  assert.match(text, /has no rules yet/);
});

test("no access stops", async () => {
  answers = { [RELEASE]: { status: 403 } };
  const { code, text } = await run("check", PROJECT);
  assert.equal(code, 1);
  assert.match(text, /No access/);
});

test("a project that isn't real is refused before anything is sent", async () => {
  for (const project of [undefined, "", "demo-logre", "demo-other", "--force", "a b", "Project"]) {
    assert.throws(() => checkProject(project));
  }
  for (const command of ["check", "deploy"]) {
    const { code, text } = await run(command, "demo-logre");
    assert.equal(code, 1);
    assert.match(text, /only exists in the emulator/);
  }
});

test("nothing is deployed to a project without a database, because that would make one in the USA", async () => {
  const deploy = () => assert.fail("It was deployed");
  await assert.rejects(deployRules(PROJECT, async () => undefined, deploy), /no database/);
});

test("a deploy is checked afterwards", async () => {
  answers = { [DATABASE]: { locationId: "europe-north2" } };
  const read = async (_, path) => answers[`/v1${path}`];
  const sends = (content) => () => Object.assign(answers, live(content));
  await deployRules(PROJECT, read, sends(rules));
  await assert.rejects(deployRules(PROJECT, read, sends("other")), /NOT the same/);
  await assert.rejects(deployRules(PROJECT, read, () => false), /were not sent/);
});

test("only the rules that are in main on GitHub now are sent", () => {
  const root = mkdtempSync(join(tmpdir(), "logre-main-"));
  const git = (where, ...args) => execFileSync("git", ["-C", join(root, where), ...args], { stdio: "pipe" });
  const write = (where, name, text) => writeFileSync(join(root, where, "firebase", name), text);
  const save = () => git("github", "-c", "user.name=T", "-c", "user.email=t@example.com", "commit", "-qam", "x");
  try {
    mkdirSync(join(root, "github/firebase"), { recursive: true });
    git("github", "init", "-q", "-b", "main");
    for (const name of ["firestore.rules", "firebase.json"]) write("github", name, "one");
    git("github", "add", ".");
    save();
    git(".", "clone", "-q", "github", "here");
    const here = join(root, "here/firebase");

    checkIsMain(here);
    for (const name of ["firestore.rules", "firebase.json"]) {
      write("here", name, "changed");
      assert.throws(() => checkIsMain(here), new RegExp(`${name} isn't the same`));
      write("here", name, "one");
    }

    write("github", "firestore.rules", "newer");
    save();
    assert.throws(() => checkIsMain(here), /isn't the same as in main/);
    git("here", "pull", "-q");
    checkIsMain(here);

    git("here", "remote", "set-url", "origin", join(root, "nowhere"));
    assert.throws(() => checkIsMain(here), /No contact with GitHub/);
  } finally {
    rmSync(root, { recursive: true });
  }
});
