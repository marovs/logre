// Weakens the rules one protection at a time. A hole that no test notices is a missing test.
import { spawn } from "node:child_process";
import { mkdtempSync, readFileSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

const rules = readFileSync(new URL("firestore.rules", import.meta.url), "utf8");
const folder = mkdtempSync(join(tmpdir(), "sabotage-"));

const householdKeys = `&& new().keys().hasOnly(['name', 'timeZone', 'schemaVersion', 'minAppVersion',
             'createdBy', 'createdAt', 'updatedBy', 'updatedAt'])`;
const householdAccess = "allow get: if active(h);\n      allow create";
const householdUpdate = `allow update: if active(h) && restamped()
        && changed().hasOnly(['minAppVersion', 'updatedBy', 'updatedAt'])
        && whole(new().minAppVersion, old().minAppVersion, sameFoodSince());`;
const dogKeyCheck = "new().keys().hasOnly(['name', 'birthDate', 'sex', 'breed'].concat(meta()))";
const weightKeyCheck = "new().keys().hasOnly(['grams', 'measuredAt', 'decision', 'usedBefore'].concat(meta()))";
const settingKeyCheck = "new().keys().hasOnly(['kind', 'value', 'effectiveFrom'].concat(meta()))";
const dogKeys = `${dogKeyCheck} && deletedOk()`;
const weightKeys = `${weightKeyCheck} && deletedOk()`;
const settingKeys = `${settingKeyCheck} && deletedOk()`;
const dogAccess = "allow read: if active(h);\n        allow create: if active(h) && stamped() && dogOk()";
const dogUpdate = "allow update: if active(h) && restamped() && dogOk()";
const weightAccess = "allow read: if active(h);\n          allow create: if active(h) && stamped() && weightOk";
const weightUpdate = "allow update: if active(h) && restamped() && weightOk";
const settingAccess = "allow read: if active(h);\n          allow create: if active(h) && stamped() && settingOk()";
const settingUpdate = "allow update: if active(h) && restamped() && deletedOk()";
const foodKeyCheck = "new().keys().hasOnly(['name', 'kind', 'kcalPerKg', 'bag'].concat(meta()))";
const foodKeys = `${foodKeyCheck} && deletedOk()`;
const foodAccess = "allow read: if active(h);\n          allow create: if active(h) && stamped() && foodOk()";
const eventKeyCheck = "new().keys().hasOnly(['type', 'startedAt', 'endedAt', 'doneBy', 'note', 'details'].concat(meta()))";
const eventKeys = `${eventKeyCheck}\n              && deletedOk() && endOk()`;
const eventEnd = "(new().type in ['sleep', 'activity']\n                && notFuture(new().endedAt) && new().endedAt >= new().startedAt)";
const eventNote = "new().doneBy is string\n              && optional('note', text(new().note, 500))";
const eventAccess = "allow read: if active(h);\n          allow create: if active(h) && stamped() && eventOk()";
const eventUpdate = "allow update: if active(h) && restamped() && eventOk() && new().type == old().type";
const foodUpdate = "allow update: if active(h) && restamped() && foodOk()";
const checkKeyCheck = "new().keys().hasOnly(['score', 'checkedAt', 'note'].concat(meta()))";
const checkKeys = `${checkKeyCheck} && deletedOk()`;
const checkNote = "\n              && optional('note', text(new().note, 500))";
const checkValues = `&& whole(new().score, 1, 9) && notFuture(new().checkedAt)${checkNote}`;
const checkAccess = "allow read: if active(h);\n          allow create: if active(h) && stamped() && checkOk()";
const checkUpdate = "allow update: if active(h) && restamped() && checkOk()";
const restamp = `new().createdBy == old().createdBy && new().createdAt == old().createdAt
        && new().updatedBy == uid() && new().updatedAt is timestamp;`;
const mealStamp = "&& new().updatedBy == uid() && new().updatedAt is timestamp\n";
const mealAccess = "allow read: if active(h);\n          allow create: if active(h) && mealOk({})";
const mealUpdate = "allow update: if active(h) && mealOk";
const inviteCreate = "allow create: if active(new().householdId)";
const inviteUpdate = "allow update: if request.auth != null\n        && changed().hasOnly(['usedBy', 'usedAt'])";
const memberOk = "return text(new().name, 40) && new().status == 'active' && new().joinedAt is timestamp;";
const memberCreate = "allow create: if request.auth != null && m == uid()";
const renames = "return active(h) && m == uid() && changed().hasOnly(['name']) && text(new().name, 40);";
const removes = "return active(h) && m != uid()\n";
const removalFields = `&& old().status == 'active' && new().status == 'removed'
            && new().removedBy == uid() && new().removedAt is timestamp;`;
const returns = `return request.auth != null && m == uid() && old().status == 'removed'
            && changed().hasOnly(['name', 'status', 'joinedAt', 'inviteCode']) && memberOk()
            && validInvite(h, new().inviteCode);`;
const signedIn = "request.auth != null";

const without = (name, text) => [name, text, ""];
/** Weakens a part of a longer text, where the part alone is found in several rules. */
const within = (name, text, part, replacement = "") => [name, text, text.replace(part, () => replacement)];

const holes = [
  ["removed members count as active", "get(member(h, uid())).data.status == 'active'", "exists(member(h, uid()))"],
  ["future times", "v < request.time + duration.value(1, 'd')", "true"],
  without("false createdBy", "new().createdBy == uid() && "),
  without("false updatedBy", " && new().updatedBy == uid()\n"),
  without("createdAt that isn't a time", "&& new().createdAt is timestamp "),
  ["updatedAt that isn't a time", "is timestamp && new().updatedAt is timestamp;", "is timestamp;"],
  within("a change of createdBy", restamp, "new().createdBy == old().createdBy", "true"),
  within("a change of createdAt", restamp, "&& new().createdAt == old().createdAt"),
  within("a change in someone else's name", restamp, "&& new().updatedBy == uid() "),
  within("a change with updatedAt that isn't a time", restamp, " && new().updatedAt is timestamp"),

  ["outsiders read a household", householdAccess, householdAccess.replace("active(h)", signedIn)],
  ["outsiders list households", householdAccess, `allow list: if ${signedIn};\n      ${householdAccess}`],
  ["household changes", householdAccess, `allow update: if active(h);\n      ${householdAccess}`],
  within("outsiders ask for a newer app", householdUpdate, "active(h) && "),
  within("asking for a newer app in someone else's name", householdUpdate, " && restamped()"),
  within("other household changes", householdUpdate, "&& changed().hasOnly(['minAppVersion', 'updatedBy', 'updatedAt'])"),
  within("asking for an older app", householdUpdate, "old().minAppVersion, same", "0, same"),
  within("asking for an app that doesn't exist", householdUpdate, "sameFoodSince())", "2000000)"),
  ["household deletion", householdAccess, `allow delete: if active(h);\n      ${householdAccess}`],
  without("unknown household fields", householdKeys),
  without("household name", "&& text(new().name, 60) "),
  without("household time zone", "&& text(new().timeZone, 60)"),
  without("household schemaVersion", "&& new().schemaVersion is int "),
  without("household minAppVersion", "&& whole(new().minAppVersion, 1, sameFoodSince())"),
  without("household without a member", "&& getAfter(member(h, uid())).data.status == 'active'"),

  ["outsiders read a member", "(m == uid() || active(h))", "true"],
  ["members can't read each other", "(m == uid() || active(h))", "(m == uid())", "too strict"],
  ["outsiders list members", "allow list: if active(h)", `allow list: if ${signedIn}`],
  within("adding someone else", memberCreate, " && m == uid()"),
  without("unknown member fields", "&& new().keys().hasOnly(['name', 'status', 'joinedAt', 'inviteCode'])"),
  within("member name", memberOk, "text(new().name, 40) && "),
  within("member status", memberOk, "new().status == 'active' && "),
  within("member joinedAt", memberOk, " && new().joinedAt is timestamp"),
  without("a founder with an invite code", "!('inviteCode' in new()) && "),
  without("joining without being the founder", " && getAfter(household(h)).data.createdBy == uid()"),
  within("a removed founder comes back", memberCreate, "create:", "create, update:"),
  within("a removed member changes their name", renames, "active(h) && "),
  within("changing someone else's name", renames, "m == uid() && "),
  within("changing more than the name", renames, "changed().hasOnly(['name']) && "),
  within("member name when it is changed", renames, " && text(new().name, 40)"),
  within("outsiders remove a member", removes, "active(h)", signedIn),
  within("removing yourself", removes, " && m != uid()"),
  without("changing more when a member is removed", "&& changed().hasOnly(['status', 'removedBy', 'removedAt'])"),
  within("removing someone twice", removalFields, "old().status == 'active' && "),
  within("unknown status when a member is removed", removalFields, "&& new().status == 'removed'"),
  within("a removal in someone else's name", removalFields, "&& new().removedBy == uid() "),
  within("a removal without a time", removalFields, " && new().removedAt is timestamp"),
  within("letting someone else back in", returns, " && m == uid()"),
  within("an active member spends an invite", returns, " && old().status == 'removed'"),
  within("changing more when a member comes back", returns, /&& changed\(\)\.hasOnly\(.*?\]\) /),
  within("invalid fields when a member comes back", returns, " && memberOk()"),
  within("a removed member comes back without an invite", returns, "validInvite(h, new().inviteCode)", "true"),

  within("outsiders make an invite", inviteCreate, "active(new().householdId)", signedIn),
  within("listing invites", inviteCreate, "allow create", `allow list: if ${signedIn};\n      allow create`),
  within("invite deletion", inviteCreate, "allow create", `allow delete: if ${signedIn};\n      allow create`),
  ["people without an identity fetch an invite", "allow get: if request.auth != null;", "allow get: if true;"],
  without("invite code", "&& code.matches('[0-9A-HJKMNP-TV-Z]{12}')"),
  without("unknown invite fields", "&& new().keys().hasOnly(['householdId', 'householdName', 'createdBy', 'makerCode', 'expiresAt'])"),
  without("an invite in someone else's name", "&& new().createdBy == uid()\n"),
  without(
    "an invite that hides which membership made it",
    "&& new().get('makerCode', null) == get(member(new().householdId, uid())).data.get('inviteCode', null)",
  ),
  without("the household's name in an invite", "&& text(new().householdName, 60)"),
  without("invites that last too long", " && new().expiresAt <= request.time + duration.value(24, 'h')"),
  within("changing more in an invite", inviteUpdate, "&& changed().hasOnly(['usedBy', 'usedAt'])"),
  without("claiming an invite in someone else's name", "&& new().usedBy == uid() "),
  without("a claim without a time", "&& new().usedAt is timestamp"),
  without("claiming an invite without joining", "&& getAfter(member(old().householdId, uid())).data.inviteCode == code"),
  ["used invites", "i.get('usedBy', null) == null && ", ""],
  ["expired invites", " && i.expiresAt > request.time", ""],
  without("an invite to another household", "before.householdId == h && "),
  without("an invite from a removed member", "&& maker.status == 'active'"),
  without(
    "an invite from before its maker was removed and came back",
    "&& maker.get('inviteCode', null) == before.get('makerCode', null)",
  ),
  without("joining without claiming the invite", "&& getAfter(invite(code)).data.usedBy == uid()"),
  ["member deletion", "allow list: if active(h);", "allow list: if active(h);\n        allow delete: if active(h);"],

  within("outsiders read a dog", dogAccess, "active(h)", signedIn),
  within("outsiders add a dog", dogAccess, "create: if active(h)", `create: if ${signedIn}`),
  within("a dog added in someone else's name", dogAccess, " && stamped()"),
  within("outsiders change a dog", dogUpdate, "active(h)", signedIn),
  within("a dog changed without a stamp", dogUpdate, " && restamped()"),
  within("a dog changed to invalid fields", dogUpdate, " && dogOk()"),
  within("dog deletion", dogAccess, "read:", "read, delete:"),
  within("unknown dog fields", dogKeys, dogKeyCheck, "true"),
  within("dog deletedAt", dogKeys, " && deletedOk()"),
  ["dog name", "&& text(new().name, 40) && day(new().birthDate)", "&& day(new().birthDate)"],
  ["dog birth date", "&& text(new().name, 40) && day(new().birthDate)", "&& text(new().name, 40)"],
  without("dog sex", "&& new().sex in ['female', 'male']"),
  without("dog breed", "&& optional('breed', text(new().breed, 60))"),

  within("outsiders read weights", weightAccess, "active(h)", signedIn),
  within("outsiders log a weight", weightAccess, "create: if active(h)", `create: if ${signedIn}`),
  within("a weight logged in someone else's name", weightAccess, " && stamped()"),
  within("outsiders change a weight", weightUpdate, "active(h)", signedIn),
  within("a weight changed without a stamp", weightUpdate, " && restamped()"),
  within("weight changes that aren't checked", `${weightUpdate}(old().get('decision', null), old().get('usedBefore', null))`, " && weightOk(old().get('decision', null), old().get('usedBefore', null))"),
  within("weight deletion", weightAccess, "read:", "read, delete:"),
  within("unknown weight fields", weightKeys, weightKeyCheck, "true"),
  within("weight deletedAt", weightKeys, " && deletedOk()"),
  without("weight grams", "&& whole(new().grams, 50, 120000)"),
  without("weight measuredAt", "&& notFuture(new().measuredAt)"),
  without("invalid decisions", "&& optional('decision', decisionOk(decision))"),
  ["changes to a weight someone else decided about", "d == before\n", "false\n", "too strict"],
  ["unknown decision fields", "d.keys().hasOnly(['use', 'grams', 'by', 'at'])", "true"],
  without("decision use", "d.use is bool && "),
  without("decision grams", "d.grams is int && "),
  without("a decision in someone else's name", "d.by == uid() && "),
  without("decision time", " && d.at is timestamp"),
  without("invalid lists of what was used before", "&& optional('usedBefore', usedBeforeOk(usedBefore))"),
  ["changes that leave what was used before alone", "list == before\n", "false\n", "too strict"],
  ["what was used before that isn't a list", "list is list && ", ""],
  ["too many weights used before", "list.size() <= 5", "true"],
  ["unknown fields in what was used before", "list[i].keys().hasOnly(['grams', 'by', 'at'])", "true"],
  without("grams used before", "&& (!('grams' in list[i]) || whole(list[i].grams, 50, 120000))"),
  ["no weight used before", "!('grams' in list[i]) || ", "", "too strict"],
  without("who changed what was used before", "&& list[i].by is string "),
  without("when something else was used", " && list[i].at is timestamp"),
  without("what was used before in someone else's name", "&& (list.size() == 0 || list[list.size() - 1].by == uid())"),
  ...[0, 1, 2, 3, 4].map((i) => [`what was used before, number ${i + 1}`, `usedOk(list, ${i})`, "true"]),

  within("outsiders read foods", foodAccess, "active(h)", signedIn),
  within("outsiders add a food", foodAccess, "create: if active(h)", `create: if ${signedIn}`),
  within("a food added in someone else's name", foodAccess, " && stamped()"),
  within("outsiders change a food", foodUpdate, "active(h)", signedIn),
  within("a food changed without a stamp", foodUpdate, " && restamped()"),
  within("a food changed to invalid fields", foodUpdate, " && foodOk()"),
  within("food deletion", foodAccess, "read:", "read, delete:"),
  within("unknown food fields", foodKeys, foodKeyCheck, "true"),
  within("food deletedAt", foodKeys, " && deletedOk()"),
  without("food name", "text(new().name, 80) && "),
  without("food kind", " && new().kind in ['dry', 'wet']"),
  without("food energy", "&& whole(new().kcalPerKg, 100, 9000)"),
  without("invalid bag readings", "&& optional('bag', bagOk(new().bag))"),
  ["unknown bag fields", "bag.keys().hasOnly(['gramsPerDay', 'dogGrams', 'readOn'])", "true"],
  ["bag grams", "whole(bag.gramsPerDay, 1, 5000)", "true"],
  ["bag weight", "whole(bag.dogGrams, 50, 120000)", "true"],
  without("bag day", " && day(bag.readOn)"),

  within("outsiders read body checks", checkAccess, "active(h)", signedIn),
  within("outsiders add a body check", checkAccess, "create: if active(h)", `create: if ${signedIn}`),
  within("a body check added in someone else's name", checkAccess, " && stamped()"),
  within("a body check added with invalid fields", checkAccess, " && checkOk()"),
  within("outsiders change a body check", checkUpdate, "active(h)", signedIn),
  within("a body check changed without a stamp", checkUpdate, " && restamped()"),
  within("a body check changed to invalid fields", checkUpdate, " && checkOk()"),
  within("body check deletion", checkAccess, "read:", "read, delete:"),
  within("unknown body check fields", checkKeys, checkKeyCheck, "true"),
  within("body check deletedAt", checkKeys, " && deletedOk()"),
  without("body check score", "&& whole(new().score, 1, 9) "),
  without("body check time", "&& notFuture(new().checkedAt)"),
  within("body check note", checkValues, checkNote),

  within("outsiders read settings", settingAccess, "active(h)", signedIn),
  within("outsiders add a setting", settingAccess, "create: if active(h)", `create: if ${signedIn}`),
  within("a setting added in someone else's name", settingAccess, " && stamped()"),
  within("outsiders delete a setting", settingUpdate, "active(h)", signedIn),
  within("a setting changed without a stamp", settingUpdate, " && restamped()"),
  within("deletedAt when a setting is changed", settingUpdate, " && deletedOk()"),
  without("editing a setting", "&& changed().hasOnly(['deletedAt', 'updatedBy', 'updatedAt'])"),
  within("setting deletion", settingAccess, "read:", "read, delete:"),
  within("unknown setting fields", settingKeys, settingKeyCheck, "true"),
  within("setting deletedAt", settingKeys, " && deletedOk()"),
  without("setting effectiveFrom", "&& notFuture(new().effectiveFrom)"),
  ["lowest adult weight", "whole(v.lowGrams, 500, 120000)", "v.lowGrams is int"],
  ["highest adult weight", "whole(v.highGrams, v.lowGrams, 120000)", "true"],
  ["unknown life stage", "v.stage in ['puppy', 'adult']", "true"],
  ["target weight", "whole(v.targetGrams, 500, 120000)", "true"],
  ["activity", "v.activity in ['low', 'moderate', 'highImpact']", "true"],
  ["percentage adjustment", "whole(v.percent, -90, 200)", "true"],
  ["unknown amount", "v.mode == 'pinned' && ", ""],
  ["pinned amount", "whole(v.dailyKcal, 1, 10000)", "true"],
  ["foods in a mix", "v.parts is list && v.parts.size() >= 1 && v.parts.size() <= 4", "true"],
  ["meal slots", "v.slots is list && v.slots.size() >= 1 && v.slots.size() <= 10", "true"],
  ["treat share", "whole(v.percent, 0, 50)", "true"],

  within("outsiders read events", eventAccess, "active(h)", signedIn),
  within("outsiders log an event", eventAccess, "create: if active(h)", `create: if ${signedIn}`),
  within("an event logged in someone else's name", eventAccess, " && stamped()"),
  within("an event with invalid fields", eventAccess, " && eventOk()"),
  within("outsiders change an event", eventUpdate, "active(h)", signedIn),
  within("an event changed without a stamp", eventUpdate, " && restamped()"),
  within("an event changed to invalid fields", eventUpdate, " && eventOk()"),
  within("an event changed to another type", eventUpdate, " && new().type == old().type"),
  within("event deletion", eventAccess, "read:", "read, delete:"),
  within("unknown event fields", eventKeys, eventKeyCheck, "true"),
  within("event deletedAt", eventKeys, " && deletedOk()"),
  ["unknown event types", "(new().type == 'toilet' && toiletOk(new().details))", "toiletOk(new().details)"],
  ["unknown event types like a treat", "(new().type == 'extra' && treatOk(new().details))", "treatOk(new().details)"],
  without("invalid trips", " && toiletOk(new().details)"),
  without("invalid treats", " && treatOk(new().details)"),
  without("event startedAt", "&& notFuture(new().startedAt) "),
  without("event without doneBy", " && new().doneBy is string"),
  within("event note", eventNote, "optional('note', text(new().note, 500))", "true"),
  ["unknown trip fields", "d.keys().hasOnly(['pee', 'poop', 'accident', 'stool'])", "true"],
  without("pee that isn't yes or no", "&& d.pee is bool "),
  without("poop that isn't yes or no", "&& d.poop is bool "),
  without("accident that isn't yes or no", "&& d.accident is bool"),
  ["unknown treat fields", "d.keys().hasOnly(['name', 'kcal', 'foodId', 'grams'])", "true"],
  without("treat name", "&& text(d.name, 80) "),
  without("treat energy", "&& whole(d.kcal, 0, 5000)"),
  without("a food without grams", "&& ('foodId' in d) == ('grams' in d)"),
  ["treat food", "text(d.foodId, 100) && ", ""],
  ["treat grams", " && whole(d.grams, 1, 1000)", ""],
  within("invalid ends", eventKeys, " && endOk()"),
  within("an end on what has none", eventEnd, "new().type in ['sleep', 'activity']", "true"),
  within("an end far in the future", eventEnd, "&& notFuture(new().endedAt) "),
  within("an end before the start", eventEnd, " && new().endedAt >= new().startedAt"),
  ["unknown event types like a nap", "(new().type == 'sleep' && new().details == {})", "new().details == {}"],
  without("details in a nap", " && new().details == {}"),
  ["unknown event types like an activity", "(new().type == 'activity' && exerciseOk(new().details))", "exerciseOk(new().details)"],
  without("invalid activities", " && exerciseOk(new().details)"),
  ["unknown activity fields", "d.keys().hasOnly(['kind'])", "true"],
  ["unknown activity kinds", "d.kind in ['walk', 'play', 'training', 'other']", "true"],
  ["unknown stool", "d.get('stool', 'firm') in ['firm', 'soft', 'loose']", "true"],

  ["outsiders read meals", mealAccess, mealAccess.replace("active(h)", signedIn)],
  ["outsiders log a first entry", mealAccess, mealAccess.replace("create: if active(h)", `create: if ${signedIn}`)],
  ["outsiders log a later entry", mealUpdate, `allow update: if ${signedIn} && mealOk`],
  ["meal deletion", mealUpdate, `allow delete: if active(h);\n          ${mealUpdate}`],
  without("unknown meal fields", "&& new().keys().hasOnly(['date', 'slotId', 'entries', 'resolution', 'updatedBy', 'updatedAt'])"),
  ["meal ID", "id == new().date + '_' + new().slotId && day(new().date)", "day(new().date)"],
  ["meal date", "&& day(new().date)\n", "\n"],
  within("false updatedBy on a meal", mealStamp, "&& new().updatedBy == uid() "),
  within("meal updatedAt", mealStamp, " && new().updatedAt is timestamp"),
  without("entry in someone else's name", "e.by == uid() && "),
  without("entry without doneBy", "e.doneBy is string && "),
  ["unknown entry state", "e.state in ['given', 'skipped']", "true"],
  without("entry time", "&& notFuture(e.at)"),
  without("entry loggedAt", "&& e.loggedAt is timestamp"),
  [
    "unknown entry fields",
    `e.keys().hasOnly(['by', 'doneBy', 'state', 'at', 'loggedAt', 'foods', 'planned', 'eatenPercent',
                'note', 'deletedAt'])`,
    "true",
  ],
  without("entry foods that aren't a list", "e.foods is list && "),
  without("too many entry foods", " && e.foods.size() <= 10"),
  without("entry planned", "&& given(e, 'planned', e.planned is map)"),
  without("entry eatenPercent", "&& given(e, 'eatenPercent', whole(e.eatenPercent, 0, 100))"),
  without("invalid answers", " && resolutionOk(before)"),
  without("unknown answer fields", "r.keys().hasOnly(['answer', 'covers', 'by', 'at']) && "),
  without("unknown answers", " && r.answer in ['same', 'twice']"),
  without("answers without a list of logs", "r.covers is list && "),
  without("answers that cover too many", " && r.covers.size() <= 20"),
  without("an answer in someone else's name", " && r.by == uid()"),
  without("answer time", " && r.at is timestamp"),
  without("entry note", "&& given(e, 'note', text(e.note, 500))"),
  without("entry deletedAt", "&& given(e, 'deletedAt', e.deletedAt is timestamp)"),
  ["removing entries", "d.removedKeys().size() == 0", "true"],
  without("adding someone else's entry", "&& d.addedKeys().hasOnly([uid()])"),
  without("changing several entries", "&& d.affectedKeys().size() <= 1"),
];

// CI splits the holes over several jobs, such as "2/4". Without a part, all of them are tried.
const [part, parts] = (process.env.SABOTAGE_PART ?? "1/1").split("/").map(Number);
if (!(Number.isInteger(part) && Number.isInteger(parts) && part >= 1 && part <= parts)) {
  throw new Error(`Invalid SABOTAGE_PART: ${process.env.SABOTAGE_PART}`);
}
const mine = [...holes.entries()].filter(([index]) => index % parts === part - 1);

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
  const queue = mine.values();
  const worker = async () => {
    for (const [index, hole] of queue) await checkHole(index, hole);
  };
  await Promise.all(Array.from({ length: 4 }, worker));
  await checkIntact("after");
}

console.log(problems.length ? problems.join("\n") : `The tests notice all ${mine.length} holes in part ${part} of ${parts}. There are ${holes.length} in total.`);
process.exit(problems.length ? 1 : 0);
