import { readFileSync } from "node:fs";
import { initializeTestEnvironment } from "@firebase/rules-unit-testing";
import { doc, FieldPath, setDoc, setLogLevel, Timestamp, writeBatch } from "firebase/firestore";

setLogLevel("silent");

export const HOME = "households/home";
export const DOG = `${HOME}/dogs/dog`;
export const MEAL = `${DOG}/meals/2026-12-28_dinner`;

const HOUR = 60 * 60 * 1000;
export const now = (offsetHours = 0) => Timestamp.fromMillis(Date.now() + offsetHours * HOUR);
export const updated = (uid) => ({ updatedBy: uid, updatedAt: now() });
export const stamps = (uid) => ({ createdBy: uid, createdAt: now(), ...updated(uid) });

const rulesFile = process.env.RULES_FILE ?? new URL("../firestore.rules", import.meta.url);

/** The tests have versions to choose from, whatever the newest one is. */
export const NEWEST_FOOD = 3;
const rules = readFileSync(rulesFile, "utf8").replace(/(function sameFoodSince\(\) { return )\d+/, (_, start) => start + NEWEST_FOOD);

export const environment = (name) =>
  initializeTestEnvironment({
    projectId: `demo-${name}${process.env.PROJECT_SUFFIX ?? ""}`,
    firestore: { rules },
  });

export const household = (uid) => ({
  name: "Home",
  timeZone: "Europe/Oslo",
  schemaVersion: 1,
  minAppVersion: 1,
  ...stamps(uid),
});
export const membership = (status = "active") => ({ name: "Test", status, joinedAt: now() });
export const dog = (uid) => ({ name: "Test", birthDate: "2026-10-01", sex: "female", ...stamps(uid) });

export const weight = (uid, extra = {}) => ({ grams: 4200, measuredAt: now(), ...stamps(uid), ...extra });
export const setting = (uid, kind, value) => ({ kind, value, effectiveFrom: now(), ...stamps(uid) });

/** Every bad value on its own, so that one protection can't hide that another is missing. */
export const each = (fields) =>
  Object.entries(fields).flatMap(([key, values]) => [values].flat().map((v) => ({ [key]: v })));

export const found = (db, uid) =>
  writeBatch(db)
    .set(doc(db, HOME), household(uid))
    .set(doc(db, `${HOME}/members/${uid}`), membership())
    .commit();

export const entry = (uid, extra = {}) => ({
  by: uid,
  doneBy: uid,
  state: "given",
  at: now(),
  loggedAt: now(),
  ...extra,
});

export const logMeal = (db, uid, { key = uid, path = MEAL, ...extra } = {}) =>
  setDoc(
    doc(db, path),
    { date: "2026-12-28", slotId: "dinner", ...updated(uid), entries: { [key]: entry(uid, extra) } },
    { mergeFields: ["date", "slotId", "updatedBy", "updatedAt", new FieldPath("entries", key)] },
  );

/** Ann founded the household. Bo is a member, Rae was removed, and Max is an outsider. */
export const seed = (env) =>
  env.withSecurityRulesDisabled(async (admin) => {
    const db = admin.firestore();
    await setDoc(doc(db, HOME), household("ann"));
    await setDoc(doc(db, `${HOME}/members/ann`), membership());
    await setDoc(doc(db, `${HOME}/members/bo`), membership());
    await setDoc(doc(db, `${HOME}/members/rae`), membership("removed"));
    await setDoc(doc(db, DOG), dog("ann"));
  });
