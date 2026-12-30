import { after, before, beforeEach, test } from "node:test";
import { assertFails, assertSucceeds } from "@firebase/rules-unit-testing";
import { collection, deleteDoc, deleteField, doc, getDocs, query, setDoc, updateDoc, where } from "firebase/firestore";
import { DOG, each, environment, now, seed, stamps, updated } from "./support.js";

const TRIP = `${DOG}/events/trip`;
const trip = (uid, extra = {}, details = {}) => ({
  type: "toilet",
  startedAt: now(),
  doneBy: uid,
  details: { pee: true, poop: false, accident: false, ...details },
  ...stamps(uid),
  ...extra,
});

let env;
const as = (uid) => env.authenticatedContext(uid).firestore();
const log = (uid, extra, details) => setDoc(doc(as(uid), TRIP), trip(uid, extra, details));

before(async () => {
  env = await environment("event");
});
beforeEach(async () => {
  await env.clearFirestore();
  await seed(env);
});
after(() => env.cleanup());

test("only active members can read, log and correct events", async () => {
  for (const uid of ["max", "rae"]) await assertFails(log(uid));
  await assertSucceeds(log("ann"));
  for (const uid of ["max", "rae"]) {
    await assertFails(getDocs(collection(as(uid), `${DOG}/events`)));
    await assertFails(updateDoc(doc(as(uid), TRIP), { "details.poop": true, ...updated(uid) }));
  }
  await assertSucceeds(getDocs(query(collection(as("bo"), `${DOG}/events`), where("startedAt", ">=", now(-72)))));
  await assertSucceeds(getDocs(query(collection(as("bo"), `${DOG}/events`), where("deletedAt", ">=", now(-72)))));
});

test("everything that can happen on a trip can be logged", async () => {
  for (const pee of [true, false]) {
    for (const poop of [true, false]) {
      for (const accident of [true, false]) {
        await env.clearFirestore();
        await seed(env);
        await assertSucceeds(log("bo", {}, { pee, poop, accident }));
      }
    }
  }
  for (const stool of ["firm", "soft", "loose"]) {
    await env.clearFirestore();
    await seed(env);
    await assertSucceeds(log("bo", { note: "x".repeat(500), startedAt: now(-5), doneBy: "ann" }, { poop: true, stool }));
  }
});

test("any member can correct, delete and restore an event, but nobody can remove it", async () => {
  await log("ann", {}, { poop: true, stool: "firm" });
  const bos = doc(as("bo"), TRIP);
  await assertSucceeds(updateDoc(bos, { "details.stool": "loose", startedAt: now(-1), ...updated("bo") }));
  await assertSucceeds(updateDoc(bos, { "details.stool": deleteField(), note: "New", doneBy: "bo", ...updated("bo") }));
  await assertSucceeds(updateDoc(bos, { deletedAt: now(), ...updated("bo") }));
  await assertSucceeds(updateDoc(bos, { "details.poop": false, ...updated("bo") }));
  await assertSucceeds(updateDoc(bos, { deletedAt: deleteField(), ...updated("bo") }));
  await assertFails(deleteDoc(bos));
});

test("nobody can log or correct an event in someone else's name", async () => {
  await assertFails(setDoc(doc(as("bo"), TRIP), trip("ann")));
  await log("ann");
  await assertFails(updateDoc(doc(as("bo"), TRIP), { "details.poop": true }));
  await assertFails(updateDoc(doc(as("bo"), TRIP), { "details.poop": true, ...updated("ann") }));
});

test("an event can't become another type", async () => {
  await env.withSecurityRulesDisabled((admin) => setDoc(doc(admin.firestore(), TRIP), trip("ann", { type: "sleep" })));
  await assertFails(updateDoc(doc(as("ann"), TRIP), { type: "toilet", ...updated("ann") }));
});

test("events with invalid fields are refused, also as corrections", async () => {
  const fields = each({
    type: ["sleep", "unknown", 1],
    startedAt: [now(25), "today", null],
    doneBy: [null, 1],
    note: ["", "x".repeat(501), 1],
    details: ["pee", null, {}],
    deletedAt: ["yes", 1],
    grams: 1,
  });
  const details = each({
    pee: [null, "yes", 1],
    poop: [null, "yes", 1],
    accident: [null, "yes", 1],
    stool: ["hard", 1],
    grams: 1,
  });
  for (const extra of fields) await assertFails(log("ann", extra));
  for (const extra of details) await assertFails(log("ann", {}, extra));
  await assertSucceeds(log("ann", { startedAt: now(23) }));
  const anns = doc(as("ann"), TRIP);
  for (const extra of fields) await assertFails(updateDoc(anns, { ...extra, ...updated("ann") }));
  for (const extra of details) {
    const [[field, value]] = Object.entries(extra);
    await assertFails(updateDoc(anns, { [`details.${field}`]: value, ...updated("ann") }));
  }
});
