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
const dogFields = `&& text(new().name, 40) && day(new().birthDate)
          && new().sex in ['female', 'male']
          && optional('breed', text(new().breed, 60))`;
const householdAccess = "allow get: if active(h);\n      allow create";
const dogAccess = "allow read: if active(h);\n        allow create: if active(h) && stamped()";
const mealAccess = "allow read: if active(h);\n          allow create: if active(h) && mealOk({})";
const mealUpdate = "allow update: if active(h) && mealOk";
const bothStamps = "new().createdBy == uid() && new().updatedBy == uid()";
const mealStamp = "&& new().updatedBy == uid() && new().updatedAt is timestamp";

const holes = [
  ["removed members count as active", "get(member(h, uid())).data.status == 'active'", "exists(member(h, uid()))"],
  ["future times", "v < request.time + duration.value(1, 'd')", "true"],
  ["false updatedBy", bothStamps, "new().createdBy == uid()"],
  ["false createdBy", bothStamps, "new().updatedBy == uid()"],
  ["stamps that aren't times", "&& new().createdAt is timestamp && new().updatedAt is timestamp;", ";"],
  ["unknown household fields", householdKeys, ""],
  ["household texts", "&& text(new().name, 60) && text(new().timeZone, 60)", ""],
  ["household versions", "&& new().schemaVersion is int && new().minAppVersion is int", ""],
  ["household without a member", "&& getAfter(member(h, uid())).data.status == 'active'", ""],
  ["household changes", householdAccess, `allow update: if active(h);\n      ${householdAccess}`],
  ["household deletion", householdAccess, `allow delete: if active(h);\n      ${householdAccess}`],
  ["outsiders read a member", "(m == uid() || active(h))", "true"],
  ["members can't read each other", "(m == uid() || active(h))", "(m == uid())"],
  ["outsiders list members", "allow list: if active(h)", "allow list: if request.auth != null"],
  ["adding someone else", "request.auth != null && m == uid()\n", "request.auth != null\n"],
  ["unknown member fields", "&& new().keys().hasOnly(['name', 'status', 'joinedAt'])", ""],
  ["member fields", "&& text(new().name, 40) && new().status == 'active' && new().joinedAt is timestamp", ""],
  ["joining without being the founder", "&& getAfter(household(h)).data.createdBy == uid()", ""],
  [
    "a removed founder comes back",
    "allow create: if request.auth != null && m == uid()",
    "allow create, update: if request.auth != null && m == uid()",
  ],
  ["member deletion", "allow list: if active(h);", "allow list: if active(h);\n        allow delete: if active(h);"],
  ["outsiders add a dog", "allow create: if active(h) && stamped()", "allow create: if stamped()"],
  ["unknown dog fields", dogKeys, ""],
  ["dog fields", dogFields, ""],
  ["outsiders read a dog", dogAccess, dogAccess.replace("read: if active(h)", "read: if request.auth != null")],
  ["dog changes and deletion", dogAccess, dogAccess.replace("read:", "read, update, delete:")],
  ["entry in someone else's name", "e.by == uid() && ", ""],
  ["entry without doneBy", "e.doneBy is string && ", ""],
  ["unknown entry state", "e.state in ['given', 'skipped']", "true"],
  ["entry time", "&& notFuture(e.at)", ""],
  ["entry loggedAt", "&& e.loggedAt is timestamp", ""],
  ["removing entries", "d.removedKeys().size() == 0", "true"],
  ["adding someone else's entry", "&& d.addedKeys().hasOnly([uid()])", ""],
  ["changing several entries", "&& d.affectedKeys().size() <= 1", ""],
  ["meal ID", "id == new().date + '_' + new().slotId && day(new().date)", "day(new().date)"],
  ["meal date", "&& day(new().date)\n", "\n"],
  ["unknown meal fields", "&& new().keys().hasOnly(['date', 'slotId', 'entries', 'updatedBy', 'updatedAt'])", ""],
  ["false updatedBy on a meal", mealStamp, "&& new().updatedAt is timestamp"],
  ["meal updatedAt", mealStamp, "&& new().updatedBy == uid()"],
  ["outsiders read meals", mealAccess, mealAccess.replace("read: if active(h)", "read: if request.auth != null")],
  ["outsiders log a first entry", mealAccess, mealAccess.replace("create: if active(h)", "create: if request.auth != null")],
  ["outsiders log a later entry", mealUpdate, "allow update: if request.auth != null && mealOk"],
  ["meal deletion", mealUpdate, `allow delete: if active(h);\n          ${mealUpdate}`],
];

const testsPass = (index, text) => {
  const file = join(folder, `${index}.rules`);
  writeFileSync(file, text);
  const env = { ...process.env, RULES_FILE: file, PROJECT_SUFFIX: `-${index}` };
  const child = spawn("node", ["--test", "test/*.test.js"], { env, cwd: import.meta.dirname, stdio: "ignore" });
  return new Promise((resolve) => child.on("exit", (code) => resolve(code === 0)));
};

if (!(await testsPass("intact", rules))) {
  console.error("The tests fail on the real rules, so sabotage proves nothing.");
  process.exit(1);
}

const problems = [];
const queue = holes.entries();
const worker = async () => {
  for (const [index, [name, find, replacement]] of queue) {
    if (rules.split(find).length !== 2) problems.push(`Update this hole, its text isn't in the rules exactly once: ${name}`);
    else if (await testsPass(index, rules.replace(find, () => replacement))) problems.push(`No test notices: ${name}`);
  }
};
await Promise.all(Array.from({ length: 4 }, worker));

console.log(problems.length ? problems.join("\n") : `The tests notice all ${holes.length} holes.`);
process.exit(problems.length ? 1 : 0);
