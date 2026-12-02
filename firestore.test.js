const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_radar_123";
const BOB_UID = "bob_radar_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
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

test("Unauthenticated users cannot read or write predictionLogs or trackedMatches", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(
    unauthDb.collection(`users/${ALICE_UID}/predictionLogs`).get()
  );
  await assertFails(
    unauthDb.collection(`users/${ALICE_UID}/trackedMatches`).get()
  );
  await assertFails(
    unauthDb.doc(`users/${ALICE_UID}/predictionLogs/log_1`).set({
      userId: ALICE_UID,
      matchId: "espn_101",
      matchTitle: "Arsenal vs Chelsea",
      competitionName: "Premier League",
      minute: 62,
      market: "NEXT_CORNER",
      selection: "Local",
      modelProbability: 0.72,
      methodology: "Poisson Dinámico",
      status: "PENDING",
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Owner can create, list, settle once, and delete predictionLogs; terminal lock blocks re-update", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/predictionLogs/log_1`).set({
      userId: ALICE_UID,
      matchId: "espn_101",
      matchTitle: "Arsenal vs Chelsea",
      competitionName: "Premier League",
      minute: 62,
      market: "NEXT_CORNER",
      selection: "Local",
      modelProbability: 0.72,
      decimalOdds: 1.85,
      expectedValue: 0.332,
      methodology: "Poisson Dinámico + Presión",
      status: "PENDING",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.collection(`users/${ALICE_UID}/predictionLogs`).get()
  );

  // Settle PENDING -> WON
  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/predictionLogs/log_1`).update({
      status: "WON",
      outcome: 1,
      brierContribution: 0.0784,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Terminal state lock prevents second update once settled
  await assertFails(
    aliceDb.doc(`users/${ALICE_UID}/predictionLogs/log_1`).update({
      status: "LOST",
      outcome: 0,
      brierContribution: 0.5184,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Shadow field injection rejected
  await assertFails(
    aliceDb.doc(`users/${ALICE_UID}/predictionLogs/log_2`).set({
      id: "log_2",
      userId: ALICE_UID,
      matchId: "espn_101",
      matchTitle: "Arsenal vs Chelsea",
      competitionName: "Premier League",
      minute: 62,
      market: "NEXT_CORNER",
      selection: "Local",
      modelProbability: 0.72,
      methodology: "Poisson",
      status: "PENDING",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/predictionLogs/log_1`).delete()
  );
});

test("Cross-user access to predictionLogs and trackedMatches is strictly denied", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const now = new Date(Date.now() - 5000);
    await db.doc(`users/${BOB_UID}/predictionLogs/bob_log`).set({
      userId: BOB_UID,
      matchId: "espn_202",
      matchTitle: "Colo-Colo vs U. de Chile",
      competitionName: "Primera División de Chile",
      minute: 35,
      market: "OVER_2_5_GOALS",
      selection: "Más de 2.5",
      modelProbability: 0.61,
      methodology: "Poisson",
      status: "PENDING",
      createdAt: now,
      updatedAt: now,
    });
    await db.doc(`users/${BOB_UID}/trackedMatches/espn_202`).set({
      userId: BOB_UID,
      matchId: "espn_202",
      competitionId: "chi_1",
      homeTeam: "Colo-Colo",
      awayTeam: "U. de Chile",
      alertsEnabled: true,
      createdAt: now,
      updatedAt: now,
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(aliceDb.doc(`users/${BOB_UID}/predictionLogs/bob_log`).get());
  await assertFails(aliceDb.collection(`users/${BOB_UID}/predictionLogs`).get());
  await assertFails(aliceDb.doc(`users/${BOB_UID}/trackedMatches/espn_202`).get());
  await assertFails(
    aliceDb.doc(`users/${BOB_UID}/trackedMatches/espn_202`).update({
      alertsEnabled: false,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Owner can create and update trackedMatches with strict key allowlist and future-timestamp rejection", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/trackedMatches/espn_303`).set({
      userId: ALICE_UID,
      matchId: "espn_303",
      competitionId: "eng_1",
      homeTeam: "Liverpool",
      awayTeam: "Manchester City",
      notes: "Presión alta por banda derecha",
      alertsEnabled: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.doc(`users/${ALICE_UID}/trackedMatches/espn_303`).update({
      alertsEnabled: false,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb.doc(`users/${ALICE_UID}/trackedMatches/espn_304`).set({
      userId: ALICE_UID,
      matchId: "espn_304",
      competitionId: "esp_1",
      homeTeam: "Real Madrid",
      awayTeam: "Barcelona",
      alertsEnabled: true,
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );
});
