const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_student_1";
const BOB_UID = "bob_student_2";
const MANAGER_UID = "manager_staff_1";
const OWNER_UID = "owner_admin_1";
const OWNER_EMAIL = "sakharepurva83@gmail.com";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function pastDate(msAgo = 2000) {
  return new Date(Date.now() - msAgo);
}

function userProfilePayload(uid, email, displayName) {
  const now = pastDate(5000);
  return {
    userId: uid,
    displayName,
    email,
    photoUrl: "https://example.com/avatar.png",
    blocked: false,
    banReason: "",
    vipUnlimited: false,
    chatCount: 0,
    imageGenCount: 0,
    noteCount: 0,
    dailyChatCount: 0,
    dailyImageCount: 0,
    usageDate: "2026-11-28",
    createdAt: now,
    updatedAt: now,
    lastActiveAt: now,
  };
}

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

test("Unauthenticated users cannot read or write any collection", async () => {
  const db = testEnv.unauthenticatedContext().firestore();
  await assertFails(db.collection("users").doc(ALICE_UID).get());
  await assertFails(db.collection("users").get());
  await assertFails(db.collection("appConfig").doc("current").get());
  await assertFails(db.collection("customRanks").get());
  await assertFails(db.collection("userRoles").get());
  await assertFails(db.collection("announcements").doc("current").get());
});

test("User profile & anti-escalation: students cannot self-grant VIP or unblock themselves", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, {
    email: "alice@edu.test",
    email_verified: true,
  }).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID, {
    email: "bob@edu.test",
    email_verified: true,
  }).firestore();

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set(
      userProfilePayload(ALICE_UID, "alice@edu.test", "Alice")
    )
  );

  // Reject creating profile with vipUnlimited = true
  await assertFails(
    bobDb.collection("users").doc(BOB_UID).set({
      ...userProfilePayload(BOB_UID, "bob@edu.test", "Bob"),
      vipUnlimited: true,
    })
  );

  // Student cannot self-grant VIP on update
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      vipUnlimited: true,
      updatedAt: pastDate(500),
    })
  );

  // Valid daily usage counter increment
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      chatCount: 1,
      dailyChatCount: 1,
      usageDate: "2026-11-28",
      updatedAt: pastDate(500),
      lastActiveAt: pastDate(500),
    })
  );

  // PII isolation
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").get());
});

test("Chat threads, grounded messages, study notes, and tasks: owner CRUD and cross-user denial", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, {
    email: "alice@edu.test",
    email_verified: true,
  }).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID, {
    email: "bob@edu.test",
    email_verified: true,
  }).firestore();

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set(
      userProfilePayload(ALICE_UID, "alice@edu.test", "Alice")
    )
  );

  const now = pastDate(3000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("chatThreads").doc("thread_1").set({
      userId: ALICE_UID,
      title: "Quadratic Equations",
      lastMessagePreview: "How do I solve x^2 - 4 = 0?",
      messageCount: 0,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("chatThreads").doc("thread_1").update({
      lastMessagePreview: "x = 2 or x = -2",
      messageCount: 2,
      updatedAt: pastDate(500),
    })
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("chatThreads").get()
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("chatMessages").doc("msg_1").set({
      userId: ALICE_UID,
      threadId: "thread_1",
      role: "model",
      text: "x = 2 or x = -2",
      hasImage: false,
      sources: ["Khan Academy|https://www.khanacademy.org"],
      feedback: "",
      createdAt: now,
      updatedAt: now,
    })
  );
  // Owner can like/dislike their own AI message
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("chatMessages").doc("msg_1").update({
      feedback: "like",
      updatedAt: pastDate(400),
    })
  );
  // Invalid feedback value rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("chatMessages").doc("msg_1").update({
      feedback: "super_like",
      updatedAt: pastDate(300),
    })
  );
  // Other user cannot read or rate Alice's messages
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("chatMessages").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("chatMessages").doc("msg_1").update({
      feedback: "dislike",
      updatedAt: pastDate(200),
    })
  );
});

test("Strict Owner Authority & Private Ranks: only Owner creates/lists/assigns ranks; normal users denied", async () => {
  const ownerDb = testEnv.authenticatedContext(OWNER_UID, {
    email: OWNER_EMAIL,
    email_verified: true,
  }).firestore();
  const spoofedOwnerDb = testEnv.authenticatedContext("spoof_uid", {
    email: OWNER_EMAIL,
    email_verified: false,
  }).firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, {
    email: "alice@edu.test",
    email_verified: true,
  }).firestore();
  const managerDb = testEnv.authenticatedContext(MANAGER_UID, {
    email: "manager@edu.test",
    email_verified: true,
  }).firestore();

  const now = pastDate(2000);

  // Seed user profiles
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set(
      userProfilePayload(ALICE_UID, "alice@edu.test", "Alice")
    )
  );
  await assertSucceeds(
    managerDb.collection("users").doc(MANAGER_UID).set(
      userProfilePayload(MANAGER_UID, "manager@edu.test", "Manager")
    )
  );

  // Owner creates custom rank 'banner_manager' with ONLY MANAGE_BANNERS permission
  await assertSucceeds(
    ownerDb.collection("customRanks").doc("banner_manager").set({
      name: "Banner Manager",
      badgeColorHex: "#10A37F",
      permissions: ["MANAGE_BANNERS"],
      systemDefault: false,
      updatedBy: OWNER_UID,
      updatedAt: now,
    })
  );

  // Owner assigns that rank to Manager
  await assertSucceeds(
    ownerDb.collection("userRoles").doc(MANAGER_UID).set({
      userId: MANAGER_UID,
      email: "manager@edu.test",
      rankId: "banner_manager",
      rankName: "Banner Manager",
      updatedBy: OWNER_UID,
      updatedAt: now,
    })
  );

  // Spoofed unverified owner and normal student CANNOT list/create/read private ranks or role assignments
  await assertFails(spoofedOwnerDb.collection("customRanks").get());
  await assertFails(aliceDb.collection("customRanks").get());
  await assertFails(aliceDb.collection("customRanks").doc("banner_manager").get());
  await assertFails(aliceDb.collection("userRoles").get());
  await assertFails(aliceDb.collection("userRoles").doc(MANAGER_UID).get());

  // Delegated Manager with ONLY MANAGE_BANNERS CAN post an announcement...
  await assertSucceeds(
    managerDb.collection("announcements").doc("current").set({
      title: "Study Event",
      message: "Join the weekend math sprint!",
      active: true,
      updatedBy: MANAGER_UID,
      updatedAt: now,
    })
  );

  // ...but CANNOT list users, ban Alice, edit AppConfig, or create/assign ranks!
  await assertFails(managerDb.collection("users").get());
  await assertFails(
    managerDb.collection("users").doc(ALICE_UID).update({
      blocked: true,
      updatedAt: pastDate(500),
    })
  );
  await assertFails(
    managerDb.collection("appConfig").doc("current").set({
      maintenanceMode: true,
      maintenanceMessage: "Hacked",
      imageGenEnabled: false,
      photoSolverEnabled: false,
      notesEnabled: false,
      systemPrompt: "bad",
      updatedBy: MANAGER_UID,
      updatedAt: now,
    })
  );
  await assertFails(
    managerDb.collection("customRanks").doc("evil").set({
      name: "Evil",
      badgeColorHex: "#FF0000",
      permissions: ["MANAGE_USERS"],
      systemDefault: false,
      updatedBy: MANAGER_UID,
      updatedAt: now,
    })
  );
  await assertFails(managerDb.collection("userRoles").get());
});

test("Owner full controls: AppConfig, VIP access, ban with reason, daily reset, and chat history audit", async () => {
  const ownerDb = testEnv.authenticatedContext(OWNER_UID, {
    email: OWNER_EMAIL,
    email_verified: true,
  }).firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, {
    email: "alice@edu.test",
    email_verified: true,
  }).firestore();

  const now = pastDate(2000);
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set(
      userProfilePayload(ALICE_UID, "alice@edu.test", "Alice")
    )
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("chatMessages").doc("m1").set({
      userId: ALICE_UID,
      threadId: "t1",
      role: "user",
      text: "What is Newton's first law?",
      hasImage: false,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Owner updates AppConfig (maintenance, feature toggles, system prompt)
  await assertSucceeds(
    ownerDb.collection("appConfig").doc("current").set({
      maintenanceMode: false,
      maintenanceMessage: "Scheduled upgrade at midnight.",
      imageGenEnabled: true,
      photoSolverEnabled: true,
      notesEnabled: true,
      systemPrompt: "Be respectful, accurate, and match user language.",
      updatedBy: OWNER_UID,
      updatedAt: now,
    })
  );

  // Students can get AppConfig (not list or write)
  await assertSucceeds(aliceDb.collection("appConfig").doc("current").get());
  await assertFails(aliceDb.collection("appConfig").get());
  await assertFails(
    aliceDb.collection("appConfig").doc("current").update({
      maintenanceMode: true,
      updatedAt: pastDate(500),
    })
  );

  // Owner inspects Alice's chat history, grants VIP, resets daily limits, and bans with reason
  await assertSucceeds(
    ownerDb.collection("users").doc(ALICE_UID).collection("chatMessages").get()
  );
  await assertSucceeds(
    ownerDb.collection("users").doc(ALICE_UID).update({
      vipUnlimited: true,
      dailyChatCount: 0,
      dailyImageCount: 0,
      usageDate: "2026-11-28",
      updatedAt: pastDate(400),
    })
  );
  await assertSucceeds(
    ownerDb.collection("users").doc(ALICE_UID).update({
      blocked: true,
      banReason: "Violation of community safety policy.",
      updatedAt: pastDate(300),
    })
  );
});
