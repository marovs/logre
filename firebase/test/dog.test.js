import assert from "node:assert/strict";
import { after, before, beforeEach, test } from "node:test";
import { assertFails, assertSucceeds } from "@firebase/rules-unit-testing";
import {
  collection,
  deleteDoc,
  deleteField,
  doc,
  getDoc,
  getDocs,
  setDoc,
  updateDoc,
  writeBatch,
} from "firebase/firestore";
import { DOG, dog, each, environment, found, HOME, now, seed, setting, stamps, updated, weight } from "./support.js";

const WEIGHT = `${DOG}/weights/weight`;
const SETTING = `${DOG}/settings/setting`;
const range = { lowGrams: 7000, highGrams: 9000 };
const rangeBy = (uid) => setting(uid, "adultWeight", range);
const yes = (uid, extra = {}) => ({ use: true, grams: 4200, by: uid, at: now(), ...extra });

let env;
const as = (uid) => env.authenticatedContext(uid).firestore();

before(async () => {
  env = await environment("dog");
});
beforeEach(async () => {
  await env.clearFirestore();
  await seed(env);
});
after(() => env.cleanup());

const addDog = (db, uid) => {
  const path = `${HOME}/dogs/new`;
  return writeBatch(db)
    .set(doc(db, path), dog(uid))
    .set(doc(db, `${path}/settings/range`), rangeBy(uid))
    .set(doc(db, `${path}/settings/stage`), setting(uid, "lifeStage", { stage: "puppy" }))
    .set(doc(db, `${path}/weights/first`), weight(uid))
    .commit();
};

test("a dog is added with its settings and first weight in one write", async () => {
  await assertSucceeds(addDog(as("bo"), "bo"));
  await assertFails(addDog(as("max"), "max"));
  await assertFails(addDog(as("rae"), "rae"));
});

test("the same new dog saved once more is refused whole, also by the one who added it", async () => {
  await assertSucceeds(addDog(as("bo"), "bo"));
  await assertSucceeds(updateDoc(doc(as("ann"), `${HOME}/dogs/new`), { name: "Changed", ...updated("ann") }));
  await assertFails(addDog(as("bo"), "bo"));
  const stored = await getDoc(doc(as("ann"), `${HOME}/dogs/new`));
  assert.equal(stored.get("name"), "Changed");
});

test("the founder adds a dog once the household is stored", async () => {
  await env.clearFirestore();
  const ann = as("ann");
  await assertSucceeds(found(ann, "ann"));
  await assertSucceeds(addDog(ann, "ann"));
});

test("any member can change a dog, and nobody can delete one", async () => {
  await assertSucceeds(updateDoc(doc(as("bo"), DOG), { name: "New", breed: "Mixed", ...updated("bo") }));
  await assertSucceeds(updateDoc(doc(as("ann"), DOG), { breed: deleteField(), ...updated("ann") }));
  for (const uid of ["max", "rae"]) await assertFails(updateDoc(doc(as(uid), DOG), { name: "New", ...updated(uid) }));
  await assertFails(deleteDoc(doc(as("ann"), DOG)));
});

test("only active members can read weights and settings", async () => {
  await setDoc(doc(as("ann"), WEIGHT), weight("ann"));
  await setDoc(doc(as("ann"), SETTING), rangeBy("ann"));
  for (const path of [WEIGHT, SETTING]) {
    await assertSucceeds(getDoc(doc(as("bo"), path)));
    for (const uid of ["max", "rae"]) await assertFails(getDoc(doc(as(uid), path)));
  }
  await assertSucceeds(getDocs(collection(as("bo"), `${DOG}/weights`)));
  await assertSucceeds(getDocs(collection(as("bo"), `${DOG}/settings`)));
});

test("only active members can write weights and settings", async () => {
  for (const uid of ["max", "rae"]) {
    await assertFails(setDoc(doc(as(uid), WEIGHT), weight(uid)));
    await assertFails(setDoc(doc(as(uid), SETTING), rangeBy(uid)));
  }
  await assertSucceeds(setDoc(doc(as("ann"), WEIGHT), weight("ann")));
  await assertSucceeds(setDoc(doc(as("ann"), SETTING), rangeBy("ann")));
  for (const uid of ["max", "rae"]) {
    await assertFails(updateDoc(doc(as(uid), WEIGHT), { grams: 4100, ...updated(uid) }));
    await assertFails(updateDoc(doc(as(uid), SETTING), { deletedAt: now(), ...updated(uid) }));
  }
});

test("nobody can write in someone else's name", async () => {
  await assertFails(setDoc(doc(as("bo"), WEIGHT), weight("ann")));
  await assertFails(setDoc(doc(as("bo"), SETTING), rangeBy("ann")));
  await assertSucceeds(setDoc(doc(as("ann"), WEIGHT), weight("ann")));
  await assertSucceeds(setDoc(doc(as("ann"), SETTING), rangeBy("ann")));
  for (const path of [DOG, WEIGHT, SETTING]) {
    const bos = doc(as("bo"), path);
    const change = { deletedAt: now() };
    await assertFails(updateDoc(bos, change));
    await assertFails(updateDoc(bos, { ...change, ...updated("ann") }));
    await assertFails(updateDoc(bos, { ...change, ...updated("bo"), updatedAt: "now" }));
    await assertFails(updateDoc(bos, { ...change, ...updated("bo"), createdBy: "bo" }));
    await assertFails(updateDoc(bos, { ...change, ...updated("bo"), createdAt: now(-1) }));
    await assertSucceeds(updateDoc(bos, { ...change, ...updated("bo") }));
  }
});

test("a weight can be corrected, deleted and restored, but never removed", async () => {
  await setDoc(doc(as("ann"), WEIGHT), weight("ann"));
  const bos = doc(as("bo"), WEIGHT);
  await assertSucceeds(updateDoc(bos, { grams: 4300, measuredAt: now(-24), ...updated("bo") }));
  await assertSucceeds(updateDoc(bos, { deletedAt: now(), ...updated("bo") }));
  await assertSucceeds(updateDoc(bos, { deletedAt: deleteField(), ...updated("bo") }));
  await assertFails(deleteDoc(bos));
});

test("weights with invalid fields are refused", async () => {
  const ann = doc(as("ann"), WEIGHT);
  const bad = { grams: [49, 120001, 4200.5, "4200"], measuredAt: [now(48), "now"], deletedAt: "now", extra: 1 };
  for (const change of each(bad)) await assertFails(setDoc(ann, weight("ann", change)));
  for (const grams of [50, 120000]) await assertSucceeds(setDoc(doc(as("ann"), `${WEIGHT}${grams}`), weight("ann", { grams })));
  await setDoc(ann, weight("ann"));
  for (const change of each(bad)) await assertFails(updateDoc(ann, { ...change, ...updated("ann") }));
});

test("a decision is made in your own name and survives other people's changes", async () => {
  const anns = doc(as("ann"), WEIGHT);
  const bos = doc(as("bo"), WEIGHT);
  await assertFails(setDoc(anns, weight("ann", { decision: yes("bo") })));
  await assertSucceeds(setDoc(anns, weight("ann", { decision: yes("ann") })));
  await assertSucceeds(updateDoc(bos, { grams: 4300, ...updated("bo") }));
  assert.equal((await getDoc(bos)).data().decision.by, "ann");
  await assertFails(updateDoc(bos, { "decision.use": false, ...updated("bo") }));
  await assertSucceeds(updateDoc(bos, { decision: yes("bo", { use: false }), ...updated("bo") }));
});

test("decisions with invalid fields are refused", async () => {
  await setDoc(doc(as("ann"), WEIGHT), weight("ann"));
  for (const change of each({ use: "yes", grams: "4200", at: "now", extra: 1 })) {
    await assertFails(updateDoc(doc(as("ann"), WEIGHT), { decision: yes("ann", change), ...updated("ann") }));
  }
  await assertFails(updateDoc(doc(as("ann"), WEIGHT), { decision: "yes", ...updated("ann") }));
});

const used = (by, extra = {}) => ({ grams: 3900, by, at: now(), ...extra });

test("what was used before is noted in your own name and survives other people's changes", async () => {
  const anns = doc(as("ann"), WEIGHT);
  const bos = doc(as("bo"), WEIGHT);
  await assertFails(setDoc(anns, weight("ann", { usedBefore: [used("bo")] })));
  await assertSucceeds(setDoc(anns, weight("ann", { usedBefore: [used("ann")] })));
  await assertSucceeds(updateDoc(bos, { grams: 4300, ...updated("bo") }));
  const before = (await getDoc(bos)).data().usedBefore;
  assert.equal(before[0].by, "ann");
  await assertFails(updateDoc(bos, { usedBefore: [used("bo"), used("ann")], ...updated("bo") }));
  await assertSucceeds(updateDoc(bos, { usedBefore: [...before, used("bo")], ...updated("bo") }));
  await assertSucceeds(updateDoc(bos, { usedBefore: [], ...updated("bo") }));
});

test("a weight is accepted without a note, with an empty one, and when no weight was used before", async () => {
  const none = { by: "ann", at: now() };
  const notes = [{}, { usedBefore: [] }, { usedBefore: [none] }, { usedBefore: Array(5).fill(used("ann")) }];
  for (const [i, note] of notes.entries()) {
    await assertSucceeds(setDoc(doc(as("ann"), `${WEIGHT}${i}`), weight("ann", note)));
  }
});

test("invalid notes of what was used before are refused", async () => {
  const ann = doc(as("ann"), WEIGHT);
  await setDoc(ann, weight("ann"));
  const refused = (usedBefore) => assertFails(updateDoc(ann, { usedBefore, ...updated("ann") }));
  for (const bad of each({ grams: [49, 120001, 3900.5, "3900"], by: 1, at: "now", extra: 1 })) {
    for (let i = 0; i < 5; i++) {
      await refused([...Array(i).fill(used("ann")), used("bo", bad), used("ann")].slice(0, 5));
    }
    await refused([...Array(4).fill(used("ann")), used("ann", bad)]);
  }
  await refused(Array(6).fill(used("ann")));
  await refused("3900");
  for (const other of [{ grams: 3900 }, {}, ""]) await refused(other);
});

test("a setting can be deleted and restored, but not edited or removed", async () => {
  await setDoc(doc(as("ann"), SETTING), rangeBy("ann"));
  const bos = doc(as("bo"), SETTING);
  await assertFails(updateDoc(bos, { value: { lowGrams: 6000, highGrams: 9000 }, ...updated("bo") }));
  await assertFails(updateDoc(bos, { effectiveFrom: now(-1), ...updated("bo") }));
  await assertFails(updateDoc(bos, { deletedAt: "now", ...updated("bo") }));
  await assertSucceeds(updateDoc(bos, { deletedAt: now(), ...updated("bo") }));
  await assertSucceeds(updateDoc(bos, { deletedAt: deleteField(), ...updated("bo") }));
  await assertFails(deleteDoc(bos));
});

const settings = {
  adultWeight: {
    good: [range, { lowGrams: 500, highGrams: 500 }, { lowGrams: 500, highGrams: 120000 }],
    bad: [
      { lowGrams: 499, highGrams: 9000 },
      { lowGrams: 7000, highGrams: 6999 },
      { lowGrams: 7000, highGrams: 120001 },
      { lowGrams: 7000 },
    ],
  },
  lifeStage: {
    good: [{ stage: "puppy" }, ...["low", "moderate", "highImpact"].map((activity) => ({ stage: "adult", targetGrams: 8000, activity }))],
    bad: [
      { stage: "senior", targetGrams: 8000, activity: "low" },
      { stage: "adult", targetGrams: 499, activity: "low" },
      { stage: "adult", targetGrams: 120001, activity: "low" },
      { stage: "adult", targetGrams: 8000, activity: "none" },
    ],
  },
  amount: {
    good: [
      { mode: "calculated", percent: -90 },
      { mode: "calculated", percent: 200 },
      { mode: "pinned", dailyKcal: 1 },
      { mode: "pinned", dailyKcal: 10000 },
    ],
    bad: [
      { mode: "calculated", percent: -91 },
      { mode: "calculated", percent: 201 },
      { mode: "pinned", dailyKcal: 0 },
      { mode: "pinned", dailyKcal: 10001 },
      { mode: "guess", percent: 0, dailyKcal: 500 },
    ],
  },
  foodMix: {
    good: [{ parts: [{}] }, { parts: [{}, {}, {}, {}] }],
    bad: [{ parts: [] }, { parts: [{}, {}, {}, {}, {}] }, { parts: "food" }],
  },
  mealSlots: {
    good: [{ slots: [{}] }, { slots: Array(10).fill({}) }],
    bad: [{ slots: [] }, { slots: Array(11).fill({}) }, { slots: "dinner" }],
  },
  treatShare: { good: [{ percent: 0 }, { percent: 50 }], bad: [{ percent: -1 }, { percent: 51 }] },
};

test("each kind of setting accepts its own values and nothing else", async () => {
  const ann = as("ann");
  const add = (kind, value) => setDoc(doc(collection(ann, `${DOG}/settings`)), setting("ann", kind, value));
  for (const [kind, { good, bad }] of Object.entries(settings)) {
    for (const value of good) await assertSucceeds(add(kind, value));
    for (const value of bad) await assertFails(add(kind, value));
  }
  await assertFails(add("colour", range));
  await assertFails(add("adultWeight", "8 kg"));
});

test("settings with invalid fields are refused", async () => {
  const ann = doc(as("ann"), SETTING);
  const bad = { effectiveFrom: [now(48), "now"], deletedAt: "now", extra: 1 };
  for (const change of each(bad)) await assertFails(setDoc(ann, { ...rangeBy("ann"), ...change }));
  for (const change of each({ createdBy: "bo", updatedBy: "bo", createdAt: "now", updatedAt: "now" })) {
    await assertFails(setDoc(ann, { ...rangeBy("ann"), ...change }));
    await assertFails(setDoc(doc(as("ann"), WEIGHT), { ...weight("ann"), ...stamps("ann"), ...change }));
  }
});
