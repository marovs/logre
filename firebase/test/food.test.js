import { after, before, beforeEach, test } from "node:test";
import { assertFails, assertSucceeds } from "@firebase/rules-unit-testing";
import { collection, deleteDoc, deleteField, doc, getDocs, setDoc, updateDoc, writeBatch } from "firebase/firestore";
import { DOG, each, environment, now, seed, setting, stamps, updated } from "./support.js";

const FOOD = `${DOG}/foods/dry`;
const bag = { gramsPerDay: 110, dogGrams: 3500, readOn: "2026-12-28" };
const food = (uid, extra = {}) => ({ name: "Test", kind: "dry", kcalPerKg: 3800, ...stamps(uid), ...extra });

let env;
const as = (uid) => env.authenticatedContext(uid).firestore();

before(async () => {
  env = await environment("food");
});
beforeEach(async () => {
  await env.clearFirestore();
  await seed(env);
});
after(() => env.cleanup());

test("the first food and its share are stored in one write", async () => {
  const add = (uid) => {
    const db = as(uid);
    return writeBatch(db)
      .set(doc(db, FOOD), food(uid))
      .set(doc(db, `${DOG}/settings/mix`), setting(uid, "foodMix", { parts: [{ foodId: "dry", percent: 100 }] }))
      .commit();
  };
  for (const uid of ["max", "rae"]) await assertFails(add(uid));
  await assertSucceeds(add("bo"));
});

test("only active members can read, add and change foods", async () => {
  for (const uid of ["max", "rae"]) await assertFails(setDoc(doc(as(uid), FOOD), food(uid)));
  await assertSucceeds(setDoc(doc(as("ann"), FOOD), food("ann")));
  for (const uid of ["max", "rae"]) {
    await assertFails(getDocs(collection(as(uid), `${DOG}/foods`)));
    await assertFails(updateDoc(doc(as(uid), FOOD), { name: "New", ...updated(uid) }));
  }
  await assertSucceeds(getDocs(collection(as("bo"), `${DOG}/foods`)));
});

test("a food can be corrected, deleted and restored, but never removed", async () => {
  await setDoc(doc(as("ann"), FOOD), food("ann", { bag }));
  const bos = doc(as("bo"), FOOD);
  await assertSucceeds(updateDoc(bos, { kcalPerKg: 3700, bag: deleteField(), ...updated("bo") }));
  await assertSucceeds(updateDoc(bos, { deletedAt: now(), ...updated("bo") }));
  await assertSucceeds(updateDoc(bos, { deletedAt: deleteField(), ...updated("bo") }));
  await assertFails(deleteDoc(bos));
});

test("nobody can add or change a food in someone else's name", async () => {
  await assertFails(setDoc(doc(as("bo"), FOOD), food("ann")));
  await setDoc(doc(as("ann"), FOOD), food("ann"));
  await assertFails(updateDoc(doc(as("bo"), FOOD), { name: "New" }));
  await assertFails(updateDoc(doc(as("bo"), FOOD), { name: "New", ...updated("ann") }));
});

test("foods with invalid fields are refused", async () => {
  const bad = each({
    name: ["", "x".repeat(81), 1],
    kind: ["raw", 1],
    kcalPerKg: [99, 9001, 3800.5, "3800"],
    deletedAt: "now",
    extra: 1,
    bag: ["110 g", ...each({ gramsPerDay: [0, 5001, "110"], dogGrams: [49, 120001], readOn: "today", extra: 1 }).map((change) => ({ ...bag, ...change }))],
  });
  const ann = doc(as("ann"), FOOD);
  for (const change of bad) await assertFails(setDoc(ann, food("ann", change)));
  await assertSucceeds(setDoc(ann, food("ann", { bag })));
  for (const change of bad) await assertFails(updateDoc(ann, { ...change, ...updated("ann") }));
});
