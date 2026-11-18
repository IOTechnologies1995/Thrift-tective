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

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validFindPayload(userId, overrides = {}) {
  const now = new Date(Date.now() - 5000);
  return {
    userId,
    itemName: "Pyrex Butterprint Bowl #443",
    makerOrBrand: "Pyrex / Corning Glass Works",
    category: "Vintage Kitchenware",
    eraOrYear: "1957-1968",
    originCountry: "United States",
    materials: "Opal milk glass",
    dimensionsOrSpecs: "2.5 Quart Cinderella Mixing Bowl",
    identifyingFeatures: "Turquoise Amish rooster and corn pattern on white milk glass",
    rarityLevel: "Uncommon",
    confidenceNote: "Check underside stamp for 443 and Corning NY mark",
    estimatedValueLow: 22.0,
    estimatedValueMid: 38.0,
    estimatedValueHigh: 65.0,
    searchQuery: "Pyrex Butterprint 443 bowl",
    ebayPriceRange: "$28 - $52",
    amazonPriceRange: "$45 - $70",
    fbMarketplacePriceRange: "$20 - $35",
    condition: "GOOD",
    resellChannel: "EBAY",
    recommendedAskPrice: 34.0,
    purchaseCost: 6.0,
    status: "APPRAISED",
    notes: "No chips, mild gloss wear on rim.",
    createdAt: now,
    updatedAt: now,
    ...overrides,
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

test("Unauthenticated user: cannot read or write finds", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("finds").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("finds").doc("find_1").set(
      validFindPayload(ALICE_UID)
    )
  );
});

test("Authenticated owner: valid create, list, and action-based updates succeed", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const findsCol = aliceDb.collection("users").doc(ALICE_UID).collection("finds");

  // List empty collection succeeds
  await assertSucceeds(findsCol.get());

  // Valid create (no @DocumentId `id` field)
  await assertSucceeds(findsCol.doc("find_1").set(validFindPayload(ALICE_UID)));

  // Action 1: Resell pricing update
  await assertSucceeds(
    findsCol.doc("find_1").update({
      condition: "EXCELLENT",
      resellChannel: "YARD_SALE",
      recommendedAskPrice: 18.0,
      purchaseCost: 5.0,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Action 3: Notes update
  await assertSucceeds(
    findsCol.doc("find_1").update({
      notes: "Cleaned with warm soapy water.",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Action 2: Status transition to LISTED then SOLD
  await assertSucceeds(
    findsCol.doc("find_1").update({
      status: "LISTED",
      updatedAt: new Date(Date.now() - 300),
    })
  );
  await assertSucceeds(
    findsCol.doc("find_1").update({
      status: "SOLD",
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Terminal state lock: SOLD items cannot be updated further
  await assertFails(
    findsCol.doc("find_1").update({
      notes: "Trying to edit after SOLD",
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // Delete remains allowed for owner cleanup
  await assertSucceeds(findsCol.doc("find_1").delete());
});

test("Cross-user isolation: Bob cannot read, create, update, or delete Alice's finds", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context
      .firestore()
      .collection("users")
      .doc(ALICE_UID)
      .collection("finds")
      .doc("alice_find")
      .set(validFindPayload(ALICE_UID));
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const aliceCol = bobDb.collection("users").doc(ALICE_UID).collection("finds");

  await assertFails(aliceCol.get());
  await assertFails(aliceCol.doc("alice_find").get());
  await assertFails(
    aliceCol.doc("bob_inject").set(validFindPayload(ALICE_UID))
  );
  await assertFails(
    aliceCol.doc("alice_find").update({
      status: "LISTED",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(aliceCol.doc("alice_find").delete());
});

test("Security hardening: rejects ghost fields, @DocumentId id field, bad enums, future timestamps, and immutable field tampering", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const findsCol = aliceDb.collection("users").doc(ALICE_UID).collection("finds");

  // Reject extra `id` field
  await assertFails(
    findsCol.doc("find_bad_id").set(validFindPayload(ALICE_UID, { id: "find_bad_id" }))
  );

  // Reject ghost field
  await assertFails(
    findsCol.doc("find_ghost").set(validFindPayload(ALICE_UID, { isAdmin: true }))
  );

  // Reject invalid enum
  await assertFails(
    findsCol.doc("find_enum").set(validFindPayload(ALICE_UID, { resellChannel: "CRAIGSLIST" }))
  );

  // Reject future timestamp
  await assertFails(
    findsCol.doc("find_future").set(
      validFindPayload(ALICE_UID, { createdAt: new Date(Date.now() + 60000) })
    )
  );

  // Create valid doc, then attempt immutable field mutation
  await assertSucceeds(findsCol.doc("find_immut").set(validFindPayload(ALICE_UID)));
  await assertFails(
    findsCol.doc("find_immut").update({
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    findsCol.doc("find_immut").update({
      itemName: "Renamed without allowed action",
      updatedAt: new Date(Date.now() - 500),
    })
  );
});
