import { after, before, beforeEach, test } from "node:test";
import assert from "node:assert/strict";
import { assertFails, assertSucceeds } from "@firebase/rules-unit-testing";
import {
  collection,
  deleteDoc,
  doc,
  getDoc,
  getDocs,
  runTransaction,
  setDoc,
  updateDoc,
  writeBatch,
} from "firebase/firestore";
import { DOG, each, environment, HOME, household, membership, now, seed } from "./support.js";

const CODE = "0123ABCDXYZ9";

let env;
const as = (uid) => env.authenticatedContext(uid).firestore();
const nobody = () => env.unauthenticatedContext().firestore();

before(async () => {
  env = await environment("member");
});
beforeEach(async () => {
  await env.clearFirestore();
  await seed(env);
});
after(() => env.cleanup());

const invitation = (uid, extra = {}) => ({
  householdId: "home",
  householdName: "Home",
  createdBy: uid,
  expiresAt: now(12),
  ...extra,
});
const invite = (uid, extra, code = CODE) => setDoc(doc(as(uid), `invites/${code}`), invitation(uid, extra));

/** Past the rules, for invites that nobody can make. */
const plant = (path, data) => env.withSecurityRulesDisabled((admin) => setDoc(doc(admin.firestore(), path), data));

const claim = (uid) => ({ usedBy: uid, usedAt: now() });
const joining = (code = CODE) => ({ name: "New", status: "active", joinedAt: now(), inviteCode: code });

const join = (uid, { code = CODE, home = HOME, member = {}, claimed = {} } = {}) => {
  const db = as(uid);
  return writeBatch(db)
    .set(doc(db, `${home}/members/${uid}`), { ...joining(code), ...member })
    .update(doc(db, `invites/${code}`), { ...claim(uid), ...claimed })
    .commit();
};
const comeBack = (uid, { code = CODE, member = {} } = {}) => {
  const db = as(uid);
  return writeBatch(db)
    .update(doc(db, `${HOME}/members/${uid}`), { ...joining(code), ...member })
    .update(doc(db, `invites/${code}`), claim(uid))
    .commit();
};
const removal = (uid) => ({ status: "removed", removedBy: uid, removedAt: now() });
const remove = (uid, target, extra = {}) =>
  updateDoc(doc(as(uid), `${HOME}/members/${target}`), { ...removal(uid), ...extra });

test("someone with an invite joins, and can then read", async () => {
  await assertSucceeds(invite("bo"));
  await assertSucceeds(join("max"));
  await assertSucceeds(getDoc(doc(as("max"), HOME)));
  await assertSucceeds(getDoc(doc(as("max"), DOG)));
});

test("only active members can make an invite, and only in their own name", async () => {
  await assertFails(invite("max"));
  await assertFails(invite("rae"));
  await assertFails(setDoc(doc(nobody(), `invites/${CODE}`), invitation("ann")));
  await assertFails(invite("bo", { createdBy: "ann" }));
});

test("invites with an invalid code are refused", async () => {
  for (const code of ["0123ABCDXYZ", "0123ABCDXYZ99", "0123abcdxyz9", "I123ABCDXYZ9", "L123ABCDXYZ9", "O123ABCDXYZ9", "U123ABCDXYZ9"]) {
    await assertFails(invite("ann", {}, code));
  }
});

test("invites with invalid fields are refused", async () => {
  const bad = { householdName: ["", "x".repeat(61), 1], expiresAt: ["later", now(25)], usedBy: "ann", extra: 1 };
  for (const change of each(bad)) await assertFails(invite("ann", change));
  await assertSucceeds(invite("ann", { expiresAt: now(23.9) }));
});

test("an invite can be fetched by its code, but never listed, changed or deleted", async () => {
  await invite("ann");
  await assertSucceeds(getDoc(doc(as("max"), `invites/${CODE}`)));
  await assertFails(getDoc(doc(nobody(), `invites/${CODE}`)));
  for (const uid of ["ann", "max"]) {
    await assertFails(getDocs(collection(as(uid), "invites")));
    await assertFails(deleteDoc(doc(as(uid), `invites/${CODE}`)));
  }
  await assertFails(invite("ann", { expiresAt: now(20) }));
  await assertFails(updateDoc(doc(as("ann"), `invites/${CODE}`), { expiresAt: now(20) }));
});

test("nobody joins without an invite that exists", async () => {
  await assertFails(setDoc(doc(as("max"), `${HOME}/members/max`), joining()));
  await assertFails(setDoc(doc(as("max"), `${HOME}/members/max`), membership()));
});

test("an expired invite is refused", async () => {
  await plant(`invites/${CODE}`, invitation("ann", { expiresAt: now(-0.01) }));
  await assertFails(join("max"));
});

test("a used invite is refused, also for the person who used it and was removed", async () => {
  await invite("ann");
  await assertSucceeds(join("max"));
  await assertFails(join("eve"));
  await assertSucceeds(remove("ann", "max"));
  await assertFails(comeBack("max"));
  await assertFails(updateDoc(doc(as("max"), `${HOME}/members/max`), joining()));
});

test("an invite from someone who has been removed is refused", async () => {
  await invite("bo");
  await remove("ann", "bo");
  await assertFails(join("max"));
});

test("an invite stops for good when its maker is removed, also if they come back", async () => {
  const [byFounder, byBo, back, new1, new2] = ["1", "2", "3", "4", "5"].map((it) => `0123ABCDXYZ${it}`);
  await invite("ann", {}, byFounder);
  await invite("bo", {}, byBo);
  await remove("bo", "ann");
  await invite("bo", {}, back);
  await assertSucceeds(comeBack("ann", { code: back }));
  await assertFails(join("max", { code: byFounder }));

  await assertFails(invite("ann", {}, new1));
  await assertFails(invite("ann", { makerCode: byFounder }, new1));
  await assertSucceeds(invite("ann", { makerCode: back }, new1));
  await assertFails(invite("bo", { makerCode: back }, new2));
  await assertSucceeds(join("max", { code: new1 }));
  await assertSucceeds(join("eve", { code: byBo }));
});

test("an invite only opens its own household", async () => {
  await plant("households/other", household("eve"));
  await plant("households/other/members/ann", membership());
  await invite("ann");
  await assertFails(join("max", { home: "households/other" }));
  const max = as("max");
  await assertFails(
    writeBatch(max)
      .set(doc(max, `${HOME}/members/max`), joining())
      .set(doc(max, "households/other/members/max"), joining())
      .update(doc(max, `invites/${CODE}`), claim("max"))
      .commit(),
  );
});

test("joining and claiming the invite can't happen apart", async () => {
  await invite("ann");
  const max = as("max");
  await assertFails(setDoc(doc(max, `${HOME}/members/max`), joining()));
  await assertFails(updateDoc(doc(max, `invites/${CODE}`), claim("max")));
  await assertFails(updateDoc(doc(as("bo"), `invites/${CODE}`), claim("bo")));
  await assertFails(updateDoc(doc(nobody(), `invites/${CODE}`), claim("max")));
  await assertSucceeds(join("max"));
  await assertFails(updateDoc(doc(max, `invites/${CODE}`), { usedAt: now(1) }));
});

test("an invite is claimed in your own name, and nothing else in it changes", async () => {
  await invite("ann");
  for (const claimed of each({ usedBy: "eve", usedAt: "now", expiresAt: now(20), householdName: "x" })) {
    await assertFails(join("max", { claimed }));
  }
  await plant(`${HOME}/members/max`, joining());
  await assertFails(updateDoc(doc(as("max"), `invites/${CODE}`), claim("eve")));
});

test("nobody can bring somebody else in along with themselves", async () => {
  await invite("ann");
  const max = as("max");
  const joined = () => writeBatch(max).set(doc(max, `${HOME}/members/max`), joining());
  await assertFails(
    joined()
      .set(doc(max, `${HOME}/members/eve`), joining())
      .update(doc(max, `invites/${CODE}`), claim("max"))
      .commit(),
  );
  await assertFails(
    joined()
      .update(doc(max, `${HOME}/members/rae`), joining())
      .update(doc(max, `invites/${CODE}`), claim("max"))
      .commit(),
  );
});

test("a new member with invalid fields is refused", async () => {
  await invite("ann");
  const bad = { name: ["", "x".repeat(41), 1], status: ["removed", "admin"], joinedAt: "now", extra: 1 };
  for (const member of each(bad)) await assertFails(join("max", { member }));
});

test("of two people racing for one invite, exactly one gets in", async () => {
  await invite("ann");
  const race = (uid) => {
    const db = as(uid);
    return runTransaction(db, async (transaction) => {
      const target = doc(db, `invites/${CODE}`);
      if ((await transaction.get(target)).data().usedBy) throw new Error("used");
      transaction.set(doc(db, `${HOME}/members/${uid}`), joining()).update(target, claim(uid));
    });
  };
  const results = await Promise.allSettled([race("max"), race("eve")]);
  assert.equal(results.filter((it) => it.status === "fulfilled").length, 1);
  const members = await getDocs(collection(as("ann"), `${HOME}/members`));
  const winner = (await getDoc(doc(as("ann"), `invites/${CODE}`))).data().usedBy;
  assert.deepEqual(members.docs.map((it) => it.id).sort(), ["ann", "bo", "rae", winner].sort());
});

test("a removed member comes back with a new invite", async () => {
  await invite("ann");
  await assertSucceeds(comeBack("rae"));
  await assertSucceeds(getDoc(doc(as("rae"), HOME)));
});

test("a removed member who comes back with invalid fields is refused", async () => {
  await invite("ann");
  const bad = { name: ["", "x".repeat(41)], status: "admin", joinedAt: "now", removedBy: "max", extra: 1 };
  for (const member of each(bad)) await assertFails(comeBack("rae", { member }));
});

test("a removed founder comes back only with an invite", async () => {
  await remove("bo", "ann");
  await assertFails(comeBack("ann"));
  await invite("bo");
  await assertSucceeds(comeBack("ann"));
});

test("an active member can't spend an invite", async () => {
  await invite("ann");
  await assertFails(comeBack("bo"));
});

test("you can change your own name, and nobody else's", async () => {
  const rename = (uid, target, changes) => updateDoc(doc(as(uid), `${HOME}/members/${target}`), changes);
  await assertSucceeds(rename("bo", "bo", { name: "Bob" }));
  await assertFails(rename("ann", "bo", { name: "Bob" }));
  await assertFails(rename("max", "bo", { name: "Bob" }));
  await assertFails(rename("rae", "rae", { name: "Ray" }));
  for (const bad of each({ name: ["", "x".repeat(41), 1] })) await assertFails(rename("bo", "bo", bad));
  for (const extra of each({ joinedAt: now(), inviteCode: CODE, extra: 1 })) {
    await assertFails(rename("bo", "bo", { name: "Bobby", ...extra }));
  }
});

test("active members can remove others, who then lose access", async () => {
  await assertSucceeds(remove("bo", "ann"));
  await assertFails(getDoc(doc(as("ann"), HOME)));
  await assertFails(getDoc(doc(as("ann"), DOG)));
  await assertSucceeds(getDoc(doc(as("ann"), `${HOME}/members/ann`)));
});

test("you can't remove yourself", async () => {
  await assertFails(remove("ann", "ann"));
});

test("outsiders and removed members can't remove anyone", async () => {
  await assertFails(remove("max", "bo"));
  await assertFails(remove("rae", "bo"));
});

test("a removal says who did it and when, and changes nothing else", async () => {
  const bad = { status: "gone", removedBy: "bo", removedAt: "now", name: "x", inviteCode: CODE, extra: 1 };
  for (const extra of each(bad)) await assertFails(remove("ann", "bo", extra));
  await assertFails(remove("ann", "rae"));
});

test("when two members remove each other, one is left", async () => {
  const results = await Promise.allSettled([remove("ann", "bo"), remove("bo", "ann")]);
  assert.equal(results.filter((it) => it.status === "fulfilled").length, 1);
});

test("a phone is replaced in one step", async () => {
  const ann = as("ann");
  await assertSucceeds(
    writeBatch(ann)
      .update(doc(ann, `${HOME}/members/bo`), removal("ann"))
      .set(doc(ann, `invites/${CODE}`), invitation("ann"))
      .commit(),
  );
  await assertFails(getDoc(doc(as("bo"), HOME)));
  await assertSucceeds(join("new"));
});
