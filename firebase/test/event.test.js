import { after, before, beforeEach, test } from "node:test";
import { assertFails, assertSucceeds } from "@firebase/rules-unit-testing";
import { collection, deleteDoc, deleteField, doc, getDocs, query, setDoc, updateDoc, where } from "firebase/firestore";
import { DOG, each, environment, now, seed, stamps, updated } from "./support.js";

const TRIP = `${DOG}/events/trip`;
const TREAT = `${DOG}/events/treat`;
const treat = (uid, details = {}) => trip(uid, { type: "extra", details: { name: "Chew", kcal: 45, ...details } });
const trip = (uid, extra = {}, details = {}) => ({
  type: "toilet",
  startedAt: now(),
  doneBy: uid,
  details: { pee: true, poop: false, accident: false, ...details },
  ...stamps(uid),
  ...extra,
});

const NAP = `${DOG}/events/nap`;
const nap = (uid, extra = {}) => trip(uid, { type: "sleep", details: {}, startedAt: now(-2), ...extra });
const walk = (uid, extra = {}) => nap(uid, { type: "activity", details: { kind: "walk" }, ...extra });

let env;
const as = (uid) => env.authenticatedContext(uid).firestore();
const give = (uid, details) => setDoc(doc(as(uid), TREAT), treat(uid, details));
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
  await env.withSecurityRulesDisabled((admin) => setDoc(doc(admin.firestore(), TRIP), trip("ann", { type: "unknown" })));
  await assertFails(updateDoc(doc(as("ann"), TRIP), { type: "toilet", ...updated("ann") }));
  await assertSucceeds(setDoc(doc(as("ann"), NAP), nap("ann")));
  await assertFails(updateDoc(doc(as("ann"), NAP), { type: "activity", details: { kind: "walk" }, ...updated("ann") }));
});

test("events with invalid fields are refused, also as corrections", async () => {
  const fields = each({
    type: ["sleep", "extra", "activity", "unknown", 1],
    endedAt: [now(1), null],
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

test("members can log a treat, with or without a food, and correct it", async () => {
  await assertFails(give("max"));
  await assertSucceeds(give("ann", { name: "x".repeat(80), kcal: 0 }));
  const bos = doc(as("bo"), TREAT);
  await assertSucceeds(updateDoc(bos, { details: { name: "Dry", kcal: 46, foodId: "dry", grams: 12 }, ...updated("bo") }));
  await assertSucceeds(
    updateDoc(bos, { "details.foodId": deleteField(), "details.grams": deleteField(), "details.kcal": 5000, ...updated("bo") }),
  );
  await assertSucceeds(updateDoc(bos, { deletedAt: now(), ...updated("bo") }));
  await assertFails(updateDoc(bos, { type: "toilet", details: trip("bo").details, ...updated("bo") }));
});

test("treats with invalid fields are refused, also as corrections", async () => {
  const food = { foodId: "dry", grams: 12 };
  const bad = [
    ...each({ name: ["", "x".repeat(81), 1, null], kcal: [-1, 5001, 4.5, "45", null], pee: true }),
    { foodId: "dry" },
    { grams: 12 },
    ...each({ foodId: ["", 1, "x".repeat(101)], grams: [0, 1001, 1.5, "12"] }).map((change) => ({ ...food, ...change })),
  ];
  for (const details of bad) await assertFails(give("ann", details));
  await assertFails(setDoc(doc(as("ann"), TREAT), { ...treat("ann"), type: "toilet" }));
  await assertSucceeds(give("ann", food));
  for (const details of bad) {
    await assertFails(updateDoc(doc(as("ann"), TREAT), { details: treat("ann", details).details, ...updated("ann") }));
  }
});

test("two people start a nap offline, one is ended and the other deleted", async () => {
  await assertFails(setDoc(doc(as("max"), NAP), nap("max")));
  await assertSucceeds(setDoc(doc(as("ann"), NAP), nap("ann")));
  await assertSucceeds(setDoc(doc(as("bo"), `${NAP}2`), nap("bo")));
  await assertSucceeds(updateDoc(doc(as("bo"), NAP), { endedAt: now(), ...updated("bo") }));
  await assertSucceeds(updateDoc(doc(as("ann"), `${NAP}2`), { deletedAt: now(), ...updated("ann") }));
  await assertSucceeds(updateDoc(doc(as("ann"), NAP), { endedAt: deleteField(), ...updated("ann") }));
});

test("every kind of activity can be logged, with or without an end", async () => {
  for (const kind of ["walk", "play", "training", "other"]) {
    await assertSucceeds(setDoc(doc(as("ann"), `${DOG}/events/${kind}`), walk("ann", { details: { kind } })));
    await assertSucceeds(updateDoc(doc(as("bo"), `${DOG}/events/${kind}`), { endedAt: now(-1), ...updated("bo") }));
    await assertSucceeds(
      updateDoc(doc(as("bo"), `${DOG}/events/${kind}`), { "details.kind": "play", note: "Fun", ...updated("bo") }),
    );
  }
});

test("an end can't be before the start, also when two people have changed one each", async () => {
  const start = now(-2);
  for (const make of [nap, walk]) {
    await env.clearFirestore();
    await seed(env);
    await assertFails(setDoc(doc(as("ann"), NAP), make("ann", { startedAt: start, endedAt: now(-3) })));
    await assertSucceeds(setDoc(doc(as("ann"), NAP), make("ann", { startedAt: start, endedAt: start })));
    await assertSucceeds(updateDoc(doc(as("bo"), NAP), { endedAt: now(-1), ...updated("bo") }));
    await assertFails(updateDoc(doc(as("ann"), NAP), { startedAt: now(), ...updated("ann") }));
  }
});

test("naps and activities with invalid fields are refused, also as corrections", async () => {
  const ends = each({ endedAt: [now(25), "today", 1, null] });
  const naps = [...ends, ...each({ details: [{ kind: "walk" }, { grams: 1 }, null, "nap"] })];
  const walks = [...ends, ...each({ details: [{}, { kind: "swim" }, { kind: 1 }, { kind: "walk", km: 2 }, null, "walk"] })];
  for (const [make, bad] of [[nap, naps], [walk, walks]]) {
    await env.clearFirestore();
    await seed(env);
    const anns = doc(as("ann"), NAP);
    for (const extra of bad) await assertFails(setDoc(anns, make("ann", extra)));
    await assertFails(setDoc(anns, make("ann", { type: "unknown" })));
    await assertSucceeds(setDoc(anns, make("ann", { endedAt: now(23) })));
    for (const extra of bad) await assertFails(updateDoc(anns, { ...extra, ...updated("ann") }));
  }
});
