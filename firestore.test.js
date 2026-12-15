const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated user cannot read or write tasks or notes", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("tasks").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_1").set({
      userId: ALICE_UID,
      title: "تست",
      listType: "PRIMARY_FOCUS",
      priority: "MEDIUM",
      status: "TODO",
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("notes").get());
});

test("Owner can create, list, and partially update tasks aligned with Kotlin model", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_1").set({
      userId: ALICE_UID,
      title: "تماس با دکتر",
      description: "",
      listType: "PRIMARY_FOCUS",
      priority: "HIGH",
      status: "TODO",
      category: "سلامت",
      fixedEvent: true,
      estimatedMinutes: 30,
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("tasks").get()
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_1").update({
      status: "DONE",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject immutable createdAt mutation
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_1").update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject ghost field / @DocumentId id key
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_2").set({
      id: "task_2",
      userId: ALICE_UID,
      title: "Extra ID",
      listType: "PRIMARY_FOCUS",
      priority: "MEDIUM",
      status: "TODO",
      createdAt: created,
      updatedAt: created,
    })
  );
});

test("Cross-user isolation blocks Bob from Alice tasks and notes", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_1").set({
      userId: ALICE_UID,
      title: "ایده پروژه",
      content: "طراحی رابط آرامش‌بخش",
      category: "ایده",
      createdAt: created,
      updatedAt: created,
    })
  );

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_1").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("notes").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_1").update({
      title: "Hijacked",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("FIX-10 owner can set and clear completedAtUtc, syncRevision, and tombstone fields cleanly", async () => {
  const rulesPkgDir = require.resolve("@firebase/rules-unit-testing");
  const firebaseCompat = require(require.resolve("firebase/compat/app", { paths: [rulesPkgDir] })).default;
  require(require.resolve("firebase/compat/firestore", { paths: [rulesPkgDir] }));
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const completedAt = Date.now() - 2000;

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_done_sync").set({
      userId: ALICE_UID,
      title: "کار تکمیل‌شده همگام‌سازی",
      listType: "PRIMARY_FOCUS",
      priority: "HIGH",
      status: "DONE",
      completedAtUtc: completedAt,
      syncRevision: 1,
      isDeleted: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Reopen clears completedAtUtc via FieldValue.delete()
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_done_sync").update({
      status: "TODO",
      completedAtUtc: firebaseCompat.firestore.FieldValue.delete(),
      syncRevision: 2,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Non-integer completedAtUtc or invalid syncRevision < 1 must be rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_bad_completed").set({
      userId: ALICE_UID,
      title: "کار نامعتبر",
      listType: "PRIMARY_FOCUS",
      priority: "MEDIUM",
      status: "DONE",
      completedAtUtc: "invalid_timestamp",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_bad_rev").set({
      userId: ALICE_UID,
      title: "یادداشت",
      content: "متن",
      category: "ایده",
      syncRevision: 0,
      createdAt: created,
      updatedAt: created,
    })
  );
});
