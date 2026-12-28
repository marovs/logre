import assert from "node:assert/strict";
import { after, before, beforeEach, test } from "node:test";
import { assertFails, assertSucceeds } from "@firebase/rules-unit-testing";
import {
  deleteDoc,
  deleteField,
  disableNetwork,
  doc,
  enableNetwork,
  getDocFromServer,
  setDoc,
  updateDoc,
} from "firebase/firestore";
import { DOG, each, entry, environment, logMeal, MEAL, now, seed, updated } from "./support.js";

const SERVED = { foodId: "dry", name: "Test", grams: 62, kcalPerKg: 3800 };

let env;
const as = (uid) => env.authenticatedContext(uid).firestore();
const entries = async (db) => (await getDocFromServer(doc(db, MEAL))).data().entries;

before(async () => {
  env = await environment("meal");
});
beforeEach(async () => {
  await env.clearFirestore();
  await seed(env);
});
after(() => env.cleanup());

test("only active members can read meals", async () => {
  await logMeal(as("ann"), "ann");
  await assertSucceeds(getDocFromServer(doc(as("bo"), MEAL)));
  await assertFails(getDocFromServer(doc(as("max"), MEAL)));
  await assertFails(getDocFromServer(doc(as("rae"), MEAL)));
});

test("only active members can log", async () => {
  await assertFails(logMeal(as("max"), "max"));
  await assertFails(logMeal(as("rae"), "rae"));
  await assertSucceeds(logMeal(as("ann"), "ann"));
  await assertFails(logMeal(as("max"), "max"));
  await assertFails(logMeal(as("rae"), "rae"));
});

test("two people who log offline both keep their entry", async () => {
  const ann = as("ann");
  const bo = as("bo");
  await Promise.all([disableNetwork(ann), disableNetwork(bo)]);
  const writes = [logMeal(ann, "ann", { note: "from ann" }), logMeal(bo, "bo", { note: "from bo" })];
  await Promise.all([enableNetwork(ann), enableNetwork(bo)]);
  await Promise.all(writes);
  const saved = await entries(ann);
  assert.equal(saved.ann.note, "from ann");
  assert.equal(saved.bo.note, "from bo");
});

test("logging again replaces your whole entry and nobody else's", async () => {
  const ann = as("ann");
  await logMeal(as("bo"), "bo");
  await logMeal(ann, "ann", { note: "first" });
  await logMeal(ann, "ann");
  const saved = await entries(ann);
  assert.ok(!("note" in saved.ann));
  assert.ok("bo" in saved);
});

test("you can't add an entry for someone else", async () => {
  await assertFails(logMeal(as("ann"), "ann", { key: "bo" }));
  await assertFails(logMeal(as("ann"), "ann", { by: "bo" }));
});

test("others' entries can be corrected but never removed", async () => {
  await logMeal(as("bo"), "bo");
  const meal = doc(as("ann"), MEAL);
  await assertSucceeds(updateDoc(meal, { "entries.bo.state": "skipped", ...updated("ann") }));
  await assertFails(updateDoc(meal, { "entries.bo": deleteField(), ...updated("ann") }));
  await assertFails(
    setDoc(meal, { date: "2026-12-28", slotId: "dinner", ...updated("ann"), entries: { ann: entry("ann") } }),
  );
  await assertFails(deleteDoc(meal));
});

test("one write changes one person's entry", async () => {
  await logMeal(as("bo"), "bo");
  await logMeal(as("ann"), "ann");
  await assertFails(
    updateDoc(doc(as("ann"), MEAL), {
      "entries.ann.state": "skipped",
      "entries.bo.state": "skipped",
      ...updated("ann"),
    }),
  );
});

test("changes carry the name of the person making them", async () => {
  await logMeal(as("bo"), "bo");
  await assertFails(updateDoc(doc(as("ann"), MEAL), { "entries.bo.state": "skipped", ...updated("bo") }));
});

test("the ID must match the date and slot", () =>
  assertFails(logMeal(as("ann"), "ann", { path: `${DOG}/meals/2026-12-27_dinner` })));

test("a meal can't be far in the future", () => assertFails(logMeal(as("ann"), "ann", { at: now(48) })));

test("entries with invalid fields are refused", async () => {
  const bad = each({
    state: "eaten",
    doneBy: 1,
    at: "now",
    loggedAt: "now",
    extra: 1,
    foods: ["62 g", { grams: 62 }],
    planned: "62 g",
    eatenPercent: [-1, 101, 50.5, "half"],
    note: "x".repeat(501),
    deletedAt: true,
  });
  for (const change of bad) await assertFails(logMeal(as("ann"), "ann", change));
  await assertFails(logMeal(as("ann"), "ann", { foods: Array(11).fill(SERVED) }));
});

test("an entry holds the foods given and the plan behind them, and can be undone", async () => {
  const planned = { foods: [SERVED], dailyKcal: 497, weightGrams: 3470, settings: [], calculator: 1 };
  await assertSucceeds(logMeal(as("ann"), "ann", { foods: [SERVED], planned }));
  await assertSucceeds(updateDoc(doc(as("ann"), MEAL), { "entries.ann.deletedAt": now(), ...updated("ann") }));
  await assertSucceeds(updateDoc(doc(as("ann"), MEAL), { "entries.ann.deletedAt": deleteField(), ...updated("ann") }));
});

test("anyone can note how much was eaten, on their own or someone else's log", async () => {
  await logMeal(as("ann"), "ann", { eatenPercent: 50 });
  await assertSucceeds(updateDoc(doc(as("bo"), MEAL), { "entries.ann.eatenPercent": 25, ...updated("bo") }));
  await assertSucceeds(updateDoc(doc(as("ann"), MEAL), { "entries.ann.eatenPercent": deleteField(), ...updated("ann") }));
});

const answer = (uid, changes) => ({
  answer: "same",
  covers: [{ by: "ann", loggedAt: now() }, { by: "bo", loggedAt: now() }],
  by: uid,
  at: now(),
  ...changes,
});
const answerAs = (uid, resolution) => updateDoc(doc(as(uid), MEAL), { resolution, ...updated(uid) });

test("a member answers whether it was the same meal, changes the answer, and takes it back", async () => {
  await logMeal(as("ann"), "ann");
  await logMeal(as("bo"), "bo");
  await assertSucceeds(answerAs("ann", answer("ann")));
  await assertSucceeds(answerAs("bo", answer("bo", { answer: "twice" })));
  await assertSucceeds(answerAs("ann", deleteField()));
});

test("an answer stays when someone else logs or corrects", async () => {
  await logMeal(as("ann"), "ann");
  await answerAs("ann", answer("ann"));
  await assertSucceeds(logMeal(as("bo"), "bo"));
  await assertSucceeds(updateDoc(doc(as("bo"), MEAL), { "entries.ann.doneBy": "bo", ...updated("bo") }));
});

test("invalid answers are refused", async () => {
  await logMeal(as("ann"), "ann");
  const bad = each({ answer: "maybe", covers: ["ann", { ann: now() }], by: "bo", at: "now", extra: 1 });
  for (const change of bad) await assertFails(answerAs("ann", answer("ann", change)));
  await assertFails(answerAs("ann", answer("ann", { covers: Array(21).fill({ by: "ann", loggedAt: now() }) })));
  await assertFails(answerAs("eve", answer("eve")));
});

test("an entry from before the app had amounts can still be changed", async () => {
  await logMeal(as("ann"), "ann");
  await assertSucceeds(updateDoc(doc(as("ann"), MEAL), { "entries.ann.deletedAt": now(), ...updated("ann") }));
});

test("meals with invalid fields are refused", async () => {
  const ann = as("ann");
  const meal = { date: "2026-12-28", slotId: "dinner", ...updated("ann"), entries: { ann: entry("ann") } };
  await assertFails(setDoc(doc(ann, MEAL), { ...meal, extra: 1 }));
  await assertFails(setDoc(doc(ann, MEAL), { ...meal, updatedAt: "now" }));
  await assertFails(setDoc(doc(ann, MEAL), { ...meal, entries: [] }));
  await assertFails(setDoc(doc(ann, `${DOG}/meals/today_dinner`), { ...meal, date: "today" }));
  await assertSucceeds(setDoc(doc(ann, MEAL), meal));
});
