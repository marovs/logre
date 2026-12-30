import { after, before, beforeEach, test } from "node:test";
import { assertFails, assertSucceeds } from "@firebase/rules-unit-testing";
import { collection, deleteDoc, doc, getDoc, getDocs, setDoc, updateDoc, writeBatch } from "firebase/firestore";
import { DOG, dog, each, environment, found, HOME, household, membership, NEWEST_FOOD, seed, updated } from "./support.js";

let env;
const as = (uid) => env.authenticatedContext(uid).firestore();

before(async () => {
  env = await environment("household");
});
beforeEach(() => env.clearFirestore());
after(() => env.cleanup());

test("a household is founded together with its first member, then gets a dog", async () => {
  const ann = as("ann");
  await assertSucceeds(found(ann, "ann"));
  await assertSucceeds(setDoc(doc(ann, DOG), dog("ann")));
});

test("a household can't be founded without a member", () =>
  assertFails(setDoc(doc(as("ann"), HOME), household("ann"))));

test("a household can't be founded in someone else's name", async () => {
  const max = as("max");
  await assertFails(
    writeBatch(max)
      .set(doc(max, HOME), household("ann"))
      .set(doc(max, `${HOME}/members/max`), membership())
      .commit(),
  );
});

test("a founder can't make someone else a member", async () => {
  const ann = as("ann");
  await assertSucceeds(found(ann, "ann"));
  await assertFails(setDoc(doc(ann, `${HOME}/members/bo`), membership()));
});

test("a dog carries the name of the person adding it", async () => {
  await seed(env);
  await assertFails(setDoc(doc(as("bo"), `${HOME}/dogs/other`), { ...dog("bo"), createdBy: "ann" }));
});

test("nobody can plant themselves in a household that doesn't exist yet", () =>
  assertFails(setDoc(doc(as("max"), `${HOME}/members/max`), membership())));

test("an existing household can't be taken over", async () => {
  await seed(env);
  await assertFails(setDoc(doc(as("max"), `${HOME}/members/max`), membership()));
  await assertFails(found(as("max"), "max"));
  await assertFails(deleteDoc(doc(as("ann"), HOME)));
});

test("only active members can read", async () => {
  await seed(env);
  const nobody = env.unauthenticatedContext().firestore();
  for (const db of [as("max"), as("rae"), nobody]) {
    await assertFails(getDoc(doc(db, HOME)));
    await assertFails(getDoc(doc(db, DOG)));
    await assertFails(getDocs(collection(db, `${HOME}/members`)));
    await assertFails(getDoc(doc(db, `${HOME}/members/ann`)));
  }
  await assertSucceeds(getDoc(doc(as("bo"), `${HOME}/members/ann`)));
  await assertSucceeds(getDoc(doc(as("bo"), HOME)));
  await assertSucceeds(getDoc(doc(as("bo"), DOG)));
  await assertSucceeds(getDocs(collection(as("bo"), `${HOME}/members`)));
});

test("nobody can list households", async () => {
  await seed(env);
  for (const uid of ["ann", "max"]) await assertFails(getDocs(collection(as(uid), "households")));
});

test("a removed member can see that they were removed, but not undo it", async () => {
  await seed(env);
  const own = doc(as("rae"), `${HOME}/members/rae`);
  await assertSucceeds(getDoc(own));
  await assertFails(updateDoc(own, { status: "active" }));
  await assertFails(setDoc(own, membership()));
});

test("a removed founder can't come back on their own", async () => {
  await seed(env);
  await env.withSecurityRulesDisabled((admin) =>
    setDoc(doc(admin.firestore(), `${HOME}/members/ann`), membership("removed")),
  );
  const ann = as("ann");
  await assertFails(setDoc(doc(ann, `${HOME}/members/ann`), membership()));
  await assertFails(found(ann, "ann"));
  await assertFails(getDoc(doc(ann, HOME)));
});

test("only active members can add a dog", async () => {
  await seed(env);
  await assertSucceeds(setDoc(doc(as("bo"), `${HOME}/dogs/bos`), dog("bo")));
  await assertFails(setDoc(doc(as("max"), `${HOME}/dogs/other`), dog("max")));
  await assertFails(setDoc(doc(as("rae"), `${HOME}/dogs/other`), dog("rae")));
});

test("members can only change which app a household asks for, and nobody can delete it or a member", async () => {
  await seed(env);
  for (const uid of ["ann", "bo", "max"]) {
    for (const change of each({ name: "New", timeZone: "Europe/Rome", schemaVersion: 2, createdBy: uid === "bo" ? "ann2" : "bo" })) {
      await assertFails(updateDoc(doc(as(uid), HOME), { minAppVersion: 2, ...change, ...updated(uid) }));
    }
    for (const path of [HOME, `${HOME}/members/bo`]) await assertFails(deleteDoc(doc(as(uid), path)));
  }
});

test("a household can ask for a newer app, but not an older one or one that doesn't exist", async () => {
  await seed(env);
  const asks = (uid, minAppVersion, stamp = updated(uid)) => updateDoc(doc(as(uid), HOME), { minAppVersion, ...stamp });
  for (const uid of ["max", "rae"]) await assertFails(asks(uid, 2));
  await assertFails(asks("bo", 2, updated("ann")));
  await assertSucceeds(asks("bo", 2));
  for (const wrong of [1, 0, NEWEST_FOOD + 1, 1000000, 2.5, "3", null]) await assertFails(asks("bo", wrong));
  await assertSucceeds(asks("ann", NEWEST_FOOD));
});

const long = "x".repeat(61);
const badStamps = { createdBy: "bo", updatedBy: "bo", createdAt: "now", updatedAt: "now" };

const foundWith = (changes, memberChanges = {}) => {
  const ann = as("ann");
  return writeBatch(ann)
    .set(doc(ann, HOME), { ...household("ann"), ...changes })
    .set(doc(ann, `${HOME}/members/ann`), { ...membership(), ...memberChanges })
    .commit();
};

test("households with invalid fields are refused", async () => {
  const bad = { ...badStamps, name: ["", long, 1], timeZone: ["", long], schemaVersion: "1", minAppVersion: [0, 1.5, NEWEST_FOOD + 1], extra: 1 };
  for (const change of each(bad)) await assertFails(foundWith(change));
  await assertSucceeds(foundWith({}));
});

test("members with invalid fields are refused", async () => {
  const bad = { name: ["", long], status: ["removed", "admin"], joinedAt: "now", inviteCode: "x", extra: 1 };
  for (const change of each(bad)) await assertFails(foundWith({}, change));
});

test("dogs with invalid fields are refused", async () => {
  await seed(env);
  const other = doc(as("ann"), `${HOME}/dogs/other`);
  const bad = { ...badStamps, name: ["", long], birthDate: ["1 May", 20260501], sex: "x", breed: ["", long], deletedAt: "now", extra: 1 };
  for (const change of each(bad)) await assertFails(setDoc(other, { ...dog("ann"), ...change }));
  await assertSucceeds(setDoc(other, { ...dog("ann"), breed: "Mixed" }));
  for (const change of each(bad)) await assertFails(updateDoc(other, { ...updated("ann"), ...change }));
});
