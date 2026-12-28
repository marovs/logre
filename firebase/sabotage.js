// Weakens the rules one protection at a time. A hole that no test notices is a missing test.
import { spawn } from "node:child_process";
import { mkdtempSync, readFileSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

const rules = readFileSync(new URL("firestore.rules", import.meta.url), "utf8");
const folder = mkdtempSync(join(tmpdir(), "sabotage-"));

const householdKeys = `&& new().keys().hasOnly(['name', 'timeZone', 'schemaVersion', 'minAppVersion',
             'createdBy', 'createdAt', 'updatedBy', 'updatedAt'])`;
const dogKeys = `&& new().keys().hasOnly(['name', 'birthDate', 'sex', 'breed',
               'createdBy', 'createdAt', 'updatedBy', 'updatedAt'])`;
const householdAccess = "allow get: if active(h);\n      allow create";
const dogAccess = "allow read: if active(h);\n        allow create: if active(h) && stamped()";
const mealAccess = "allow read: if active(h);\n          allow create: if active(h) && mealOk({})";
const mealUpdate = "allow update: if active(h) && mealOk";
const signedIn = "request.auth != null";

const without = (name, text) => [name, text, ""];

const holes = [
  ["removed members count as active", "get(member(h, uid())).data.status == 'active'", "exists(member(h, uid()))"],
  ["future times", "v < request.time + duration.value(1, 'd')", "true"],
  without("false createdBy", "new().createdBy == uid() && "),
  without("false updatedBy", " && new().updatedBy == uid()\n"),
  without("createdAt that isn't a time", "&& new().createdAt is timestamp "),
  ["updatedAt that isn't a time", "&& new().updatedAt is timestamp;", ";"],

  ["outsiders read a household", householdAccess, householdAccess.replace("active(h)", signedIn)],
  ["outsiders list households", householdAccess, `allow list: if ${signedIn};\n      ${householdAccess}`],
  ["household changes", householdAccess, `allow update: if active(h);\n      ${householdAccess}`],
  ["household deletion", householdAccess, `allow delete: if active(h);\n      ${householdAccess}`],
  without("unknown household fields", householdKeys),
  without("household name", "&& text(new().name, 60) "),
  without("household time zone", "&& text(new().timeZone, 60)"),
  without("household schemaVersion", "&& new().schemaVersion is int "),
  without("household minAppVersion", "&& new().minAppVersion is int"),
  without("household without a member", "&& getAfter(member(h, uid())).data.status == 'active'"),

  ["outsiders read a member", "(m == uid() || active(h))", "true"],
  ["members can't read each other", "(m == uid() || active(h))", "(m == uid())", "too strict"],
  ["outsiders list members", "allow list: if active(h)", `allow list: if ${signedIn}`],
  ["adding someone else", "request.auth != null && m == uid()\n", "request.auth != null\n"],
  without("unknown member fields", "&& new().keys().hasOnly(['name', 'status', 'joinedAt'])"),
  ["member name", "&& text(new().name, 40) && new().status", "&& new().status"],
  // Member status isn't here: founding already requires an active member. Add it when invites can create members.
  without("member joinedAt", "&& new().joinedAt is timestamp"),
  without("joining without being the founder", "&& getAfter(household(h)).data.createdBy == uid()"),
  [
    "a removed founder comes back",
    "allow create: if request.auth != null && m == uid()",
    "allow create, update: if request.auth != null && m == uid()",
  ],
  ["member deletion", "allow list: if active(h);", "allow list: if active(h);\n        allow delete: if active(h);"],

  ["outsiders add a dog", "allow create: if active(h) && stamped()", "allow create: if stamped()"],
  ["outsiders read a dog", dogAccess, dogAccess.replace("active(h)", signedIn)],
  ["dog changes", dogAccess, dogAccess.replace("read:", "read, update:")],
  ["dog deletion", dogAccess, dogAccess.replace("read:", "read, delete:")],
  without("unknown dog fields", dogKeys),
  ["dog name", "&& text(new().name, 40) && day(new().birthDate)", "&& day(new().birthDate)"],
  ["dog birth date", "&& text(new().name, 40) && day(new().birthDate)", "&& text(new().name, 40)"],
  without("dog sex", "&& new().sex in ['female', 'male']"),
  without("dog breed", "&& optional('breed', text(new().breed, 60))"),

  ["outsiders read meals", mealAccess, mealAccess.replace("active(h)", signedIn)],
  ["outsiders log a first entry", mealAccess, mealAccess.replace("create: if active(h)", `create: if ${signedIn}`)],
  ["outsiders log a later entry", mealUpdate, `allow update: if ${signedIn} && mealOk`],
  ["meal deletion", mealUpdate, `allow delete: if active(h);\n          ${mealUpdate}`],
  without("unknown meal fields", "&& new().keys().hasOnly(['date', 'slotId', 'entries', 'updatedBy', 'updatedAt'])"),
  ["meal ID", "id == new().date + '_' + new().slotId && day(new().date)", "day(new().date)"],
  ["meal date", "&& day(new().date)\n", "\n"],
  without("false updatedBy on a meal", "&& new().updatedBy == uid() "),
  ["meal updatedAt", "&& new().updatedAt is timestamp\n", "\n"],
  without("entry in someone else's name", "e.by == uid() && "),
  without("entry without doneBy", "e.doneBy is string && "),
  ["unknown entry state", "e.state in ['given', 'skipped']", "true"],
  without("entry time", "&& notFuture(e.at)"),
  without("entry loggedAt", "&& e.loggedAt is timestamp"),
  ["removing entries", "d.removedKeys().size() == 0", "true"],
  without("adding someone else's entry", "&& d.addedKeys().hasOnly([uid()])"),
  without("changing several entries", "&& d.affectedKeys().size() <= 1"),
];

const run = (name, text) => {
  const file = join(folder, `${name}.rules`);
  writeFileSync(file, text);
  const env = { ...process.env, RULES_FILE: file, PROJECT_SUFFIX: `-${name}` };
  const child = spawn("node", ["--test", "test/*.test.js"], { env, cwd: import.meta.dirname });
  let output = "";
  child.stdout.on("data", (data) => (output += data));
  child.stderr.on("data", (data) => (output += data));
  return new Promise((resolve) => child.on("close", (code) => resolve({ passed: code === 0, output })));
};

// A test that fails for another reason, such as invalid rules or a dead emulator, proves nothing.
const noticed = {
  "too open": "Expected request to fail, but it succeeded",
  "too strict": "permission-denied",
};

const problems = [];

const checkIntact = async (when) => {
  const { passed, output } = await run(`intact-${when}`, rules);
  if (!passed) problems.push(`The tests fail on the real rules ${when} the sabotage:\n${output}`);
};

const checkHole = async (index, [name, find, replacement, kind = "too open"]) => {
  const count = rules.split(find).length - 1;
  if (count !== 1) return problems.push(`Update this hole, its text is in the rules ${count} times: ${name}`);
  const { passed, output } = await run(index, rules.replace(find, () => replacement));
  if (passed) problems.push(`No test notices: ${name}`);
  else if (!output.includes(noticed[kind])) problems.push(`The tests fail for the wrong reason: ${name}\n${output}`);
};

await checkIntact("before");
if (!problems.length) {
  const queue = holes.entries();
  const worker = async () => {
    for (const [index, hole] of queue) await checkHole(index, hole);
  };
  await Promise.all(Array.from({ length: 4 }, worker));
  await checkIntact("after");
}

console.log(problems.length ? problems.join("\n") : `The tests notice all ${holes.length} holes.`);
process.exit(problems.length ? 1 : 0);
