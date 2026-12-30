import { after, before, beforeEach, test } from "node:test";
import { assertFails, assertSucceeds } from "@firebase/rules-unit-testing";
import { collection, deleteDoc, deleteField, doc, getDocs, setDoc, updateDoc } from "firebase/firestore";
import { DOG, each, environment, now, seed, stamps, updated } from "./support.js";

const CHECK = `${DOG}/bodyChecks/first`;
const check = (uid, extra = {}) => ({ score: 5, checkedAt: now(), ...stamps(uid), ...extra });

let env;
const as = (uid) => env.authenticatedContext(uid).firestore();

before(async () => {
  env = await environment("bodycheck");
});
beforeEach(async () => {
  await env.clearFirestore();
  await seed(env);
});
after(() => env.cleanup());

test("only active members can read, add and change body checks", async () => {
  for (const uid of ["max", "rae"]) await assertFails(setDoc(doc(as(uid), CHECK), check(uid)));
  await assertSucceeds(setDoc(doc(as("ann"), CHECK), check("ann")));
  for (const uid of ["max", "rae"]) {
    await assertFails(getDocs(collection(as(uid), `${DOG}/bodyChecks`)));
    await assertFails(updateDoc(doc(as(uid), CHECK), { score: 4, ...updated(uid) }));
  }
  await assertSucceeds(getDocs(collection(as("bo"), `${DOG}/bodyChecks`)));
});

test("a body check can be corrected, deleted and restored, but never removed", async () => {
  await setDoc(doc(as("ann"), CHECK), check("ann", { note: "Test" }));
  const bos = doc(as("bo"), CHECK);
  await assertSucceeds(updateDoc(bos, { score: 6, note: deleteField(), ...updated("bo") }));
  await assertSucceeds(updateDoc(bos, { deletedAt: now(), ...updated("bo") }));
  await assertSucceeds(updateDoc(bos, { deletedAt: deleteField(), ...updated("bo") }));
  await assertFails(deleteDoc(bos));
});

test("nobody can add or change a body check in someone else's name", async () => {
  await assertFails(setDoc(doc(as("bo"), CHECK), check("ann")));
  await setDoc(doc(as("ann"), CHECK), check("ann"));
  await assertFails(updateDoc(doc(as("bo"), CHECK), { score: 4 }));
  await assertFails(updateDoc(doc(as("bo"), CHECK), { score: 4, ...updated("ann") }));
});

test("every score from 1 to 9 is accepted", async () => {
  for (let score = 1; score <= 9; score++) {
    await assertSucceeds(setDoc(doc(as("ann"), `${DOG}/bodyChecks/check${score}`), check("ann", { score })));
  }
});

test("body checks with invalid fields are refused", async () => {
  const bad = each({
    score: [0, 10, 4.5, "5", null],
    checkedAt: [now(48), "2026-12-28"],
    note: ["", "x".repeat(501), 1],
    deletedAt: "now",
    extra: 1,
  });
  const ann = doc(as("ann"), CHECK);
  for (const change of bad) await assertFails(setDoc(ann, check("ann", change)));
  await assertSucceeds(setDoc(ann, check("ann", { note: "x".repeat(500) })));
  for (const change of bad) await assertFails(updateDoc(ann, { ...change, ...updated("ann") }));
});
