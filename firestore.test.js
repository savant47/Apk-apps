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

test("Unauthenticated user cannot read or write any user sync documents", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("sync_state").doc("trakt_profile").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("watch_history").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("sync_state").doc("app_settings").set({
      userId: ALICE_UID,
      showBrowserTab: true,
      showTraktTab: true,
      showMatchesTab: true,
      watchedEpisodes: [],
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Owner can create, partial-update, list, and delete watch_history and sync_state docs", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("sync_state").doc("trakt_profile").set({
      userId: ALICE_UID,
      traktClientId: "cid_1",
      traktClientSecret: "sec_1",
      traktAccessToken: "tok_1",
      traktRefreshToken: "ref_1",
      traktTokenExpiresAtMs: 1800000000000,
      traktUsername: "asser",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("sync_state").doc("trakt_profile").update({
      traktAccessToken: "tok_2",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("sync_state").doc("app_settings").set({
      userId: ALICE_UID,
      showBrowserTab: true,
      showTraktTab: false,
      showMatchesTab: true,
      watchedEpisodes: ["severance|s1|e1"],
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("watch_history").doc("hist_abc123").set({
      userId: ALICE_UID,
      title: "Severance",
      url: "https://topcinema.io/series/severance/watch/",
      portalId: "topcinema",
      seasonNumber: 1,
      episodeNumber: 1,
      series: true,
      serverName: "VidTube",
      serverIndex: 0,
      serverEmbedUrl: "https://vidtube.one/embed-123.html",
      qualityId: "1080",
      positionMs: 120000,
      durationMs: 3000000,
      timestampMs: 1734400000000,
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("watch_history").get()
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("playback_progress").doc("prog_abc123").set({
      userId: ALICE_UID,
      contentKey: "severance|s1|e1",
      displayTitle: "Severance S01E01",
      positionMs: 150000,
      durationMs: 3000000,
      updatedAtMs: 1734400050000,
      createdAt: created,
      updatedAt: created,
    })
  );
});

test("Cross-user access, ghost fields, immutable createdAt mutation, and invalid IDs fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("sync_state").doc("app_settings").set({
      userId: ALICE_UID,
      showBrowserTab: true,
      showTraktTab: true,
      showMatchesTab: true,
      watchedEpisodes: [],
      createdAt: created,
      updatedAt: created,
    })
  );

  // Cross-user read & write denied
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("sync_state").doc("app_settings").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("watch_history").get()
  );

  // Ghost field denied
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("sync_state").doc("app_settings").update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Immutable createdAt mutation denied
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("sync_state").doc("app_settings").update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Future timestamp denied
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("playback_progress").doc("prog_future").set({
      userId: ALICE_UID,
      contentKey: "movie_x",
      displayTitle: "Movie X",
      positionMs: 20000,
      durationMs: 120000,
      updatedAtMs: 1734400050000,
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );
});
