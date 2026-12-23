const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ADMIN_UID = "admin_owner_1";
const ADMIN_EMAIL = "mosharf104@gmail.com";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function adminContext() {
  return testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  });
}

function spoofedAdminContext() {
  return testEnv.authenticatedContext("spoof_uid", {
    email: ADMIN_EMAIL,
    email_verified: false,
  });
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
  if (testEnv) await testEnv.cleanup();
});

beforeEach(async () => {
  if (testEnv) await testEnv.clearFirestore();
});

test("Ad banners: active banner readable publicly; inactive and writes denied to non-admin & spoofed email", async () => {
  const past = new Date(Date.now() - 5000);
  const adminDb = adminContext().firestore();
  const spoofDb = spoofedAdminContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  // Admin creates active & inactive banners
  await assertSucceeds(
    adminDb.collection("ad_banners").doc("current").set({
      title: "إعلان مباشر",
      description: "عرض حصري",
      imageUrl: "https://example.com/banner.jpg",
      targetUrl: "https://example.com/offer",
      ctaLabel: "عرض التفاصيل",
      active: true,
      updatedBy: ADMIN_UID,
      updatedAt: past,
    })
  );
  await assertSucceeds(
    adminDb.collection("ad_banners").doc("draft_1").set({
      title: "مسودة داخلية",
      active: false,
      updatedBy: ADMIN_UID,
      updatedAt: past,
    })
  );

  // Public & signed-in can read active banner & query active==true
  await assertSucceeds(unauthDb.collection("ad_banners").doc("current").get());
  await assertSucceeds(unauthDb.collection("ad_banners").where("active", "==", true).get());

  // Inactive banner hidden from non-admin
  await assertFails(unauthDb.collection("ad_banners").doc("draft_1").get());
  await assertFails(aliceDb.collection("ad_banners").doc("draft_1").get());
  await assertFails(unauthDb.collection("ad_banners").get());

  // Admin can list all banners
  await assertSucceeds(adminDb.collection("ad_banners").get());

  // Spoofed unverified admin & regular user cannot write banners
  await assertFails(
    spoofDb.collection("ad_banners").doc("current").update({
      title: "Spoofed",
      updatedBy: "spoof_uid",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    aliceDb.collection("ad_banners").doc("evil").set({
      title: "Evil",
      active: true,
      updatedBy: ALICE_UID,
      updatedAt: past,
    })
  );

  // Reject unsafe non-https URL
  await assertFails(
    adminDb.collection("ad_banners").doc("bad_url").set({
      title: "Bad URL",
      targetUrl: "javascript:alert(1)",
      active: true,
      updatedBy: ADMIN_UID,
      updatedAt: past,
    })
  );
});

test("Unique banner viewers: deduplicated per userId, +1 increments only, no cross-user snooping", async () => {
  const past = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("ad_banners").doc("current").set({
      title: "Banner",
      active: true,
      updatedBy: ADMIN_UID,
      updatedAt: past,
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const adminDb = adminContext().firestore();

  // Unauthenticated cannot record viewer
  await assertFails(
    unauthDb.collection("ad_banners").doc("current").collection("viewers").doc("anon").set({
      userId: "anon",
      bannerId: "current",
      viewCount: 1,
      clickCount: 0,
      firstViewedAt: past,
      lastViewedAt: past,
    })
  );

  // Alice creates her single viewer record (viewCount=1)
  await assertSucceeds(
    aliceDb.collection("ad_banners").doc("current").collection("viewers").doc(ALICE_UID).set({
      userId: ALICE_UID,
      bannerId: "current",
      viewCount: 1,
      clickCount: 0,
      firstViewedAt: past,
      lastViewedAt: past,
    })
  );

  // Alice increments viewCount by +1
  await assertSucceeds(
    aliceDb.collection("ad_banners").doc("current").collection("viewers").doc(ALICE_UID).update({
      viewCount: 2,
      lastViewedAt: new Date(Date.now() - 1000),
    })
  );

  // Alice cannot jump viewCount by +10
  await assertFails(
    aliceDb.collection("ad_banners").doc("current").collection("viewers").doc(ALICE_UID).update({
      viewCount: 12,
      lastViewedAt: new Date(Date.now() - 500),
    })
  );

  // Alice records click (+1)
  await assertSucceeds(
    aliceDb.collection("ad_banners").doc("current").collection("viewers").doc(ALICE_UID).update({
      clickCount: 1,
      lastClickedAt: new Date(Date.now() - 500),
    })
  );

  // Bob cannot read Alice's viewer doc or list viewers
  await assertFails(bobDb.collection("ad_banners").doc("current").collection("viewers").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("ad_banners").doc("current").collection("viewers").get());

  // Admin can list all viewers to compute unique viewers / impressions / clicks
  await assertSucceeds(adminDb.collection("ad_banners").doc("current").collection("viewers").get());
});

test("App presence telemetry: owner-scoped create/update, immutable firstSeenAt, admin-only list", async () => {
  const past = new Date(Date.now() - 10000);
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const adminDb = adminContext().firestore();

  await assertSucceeds(
    aliceDb.collection("app_users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      routerFamily: "HUAWEI",
      routerModel: "DN8245V-56",
      appVersion: "2.12",
      lastDayKey: "2026-12-22",
      lastMonthKey: "2026-12",
      firstSeenAt: past,
      lastSeenAt: past,
    })
  );

  // Future timestamp rejected
  await assertFails(
    bobDb.collection("app_users").doc(BOB_UID).set({
      userId: BOB_UID,
      routerFamily: "ZTE",
      appVersion: "2.12",
      lastDayKey: "2026-12-22",
      lastMonthKey: "2026-12",
      firstSeenAt: new Date(Date.now() + 60000),
      lastSeenAt: new Date(Date.now() + 60000),
    })
  );

  // Heartbeat update preserves firstSeenAt
  await assertSucceeds(
    aliceDb.collection("app_users").doc(ALICE_UID).update({
      routerFamily: "ZTE",
      routerModel: "H168N",
      lastSeenAt: new Date(Date.now() - 1000),
    })
  );

  // Reject mutating firstSeenAt
  await assertFails(
    aliceDb.collection("app_users").doc(ALICE_UID).update({
      firstSeenAt: new Date(Date.now() - 500),
      lastSeenAt: new Date(Date.now() - 500),
    })
  );

  // Reject shadow ghost field
  await assertFails(
    aliceDb.collection("app_users").doc(ALICE_UID).update({
      isAdmin: true,
      lastSeenAt: new Date(Date.now() - 500),
    })
  );

  // Non-admin cannot list all app users
  await assertFails(aliceDb.collection("app_users").get());
  await assertFails(bobDb.collection("app_users").doc(ALICE_UID).get());

  // Admin can list all app users
  await assertSucceeds(adminDb.collection("app_users").get());
});

test("Support tickets: user creates NEW ticket with optional screenshot; cannot read others or self-resolve; admin manages inbox", async () => {
  const past = new Date(Date.now() - 5000);
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const adminDb = adminContext().firestore();

  // Unauthenticated cannot submit
  await assertFails(
    unauthDb.collection("support_tickets").doc("t1").set({
      userId: "anon",
      category: "FEATURE_BUG",
      message: "Problem here",
      routerFamily: "HUAWEI",
      appVersion: "2.12",
      status: "NEW",
      createdAt: past,
      updatedAt: past,
    })
  );

  // Alice creates ticket with optional screenshotBase64
  await assertSucceeds(
    aliceDb.collection("support_tickets").doc("t_alice").set({
      userId: ALICE_UID,
      category: "ROUTER_MODEL",
      message: "راوتر ZTE H168N بيفتح لكن مش بيقرا سرعة الخط",
      routerFamily: "ZTE",
      routerModel: "H168N",
      appVersion: "2.12",
      screenshotBase64: "iVBORw0KGgoAAAANSUhEUg==",
      diagnosticSummary: "gw=192.168.1.1 family=ZTE",
      status: "NEW",
      createdAt: past,
      updatedAt: past,
    })
  );

  // Alice cannot set adminNote or RESOLVED on create
  await assertFails(
    aliceDb.collection("support_tickets").doc("t_bad").set({
      userId: ALICE_UID,
      category: "SUGGESTION",
      message: "Bypass status",
      routerFamily: "HUAWEI",
      appVersion: "2.12",
      status: "RESOLVED",
      createdAt: past,
      updatedAt: past,
    })
  );

  // Alice can query her own tickets; Bob cannot read Alice's ticket or list unfiltered
  await assertSucceeds(
    aliceDb.collection("support_tickets").where("userId", "==", ALICE_UID).get()
  );
  await assertFails(bobDb.collection("support_tickets").doc("t_alice").get());
  await assertFails(bobDb.collection("support_tickets").get());

  // Alice cannot update status herself
  await assertFails(
    aliceDb.collection("support_tickets").doc("t_alice").update({
      status: "RESOLVED",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Admin can reply inside ticket chat messages; user can reply in own thread; Bob blocked
  await assertSucceeds(
    aliceDb.collection("support_tickets").doc("t_alice").collection("messages").doc("m_user").set({
      ticketId: "t_alice",
      ticketOwnerId: ALICE_UID,
      senderId: ALICE_UID,
      senderRole: "USER",
      text: "بعت لحضرتك تفاصيل إضافية",
      createdAt: new Date(Date.now() - 800),
    })
  );
  // User cannot spoof ADMIN role
  await assertFails(
    aliceDb.collection("support_tickets").doc("t_alice").collection("messages").doc("m_spoof").set({
      ticketId: "t_alice",
      ticketOwnerId: ALICE_UID,
      senderId: ALICE_UID,
      senderRole: "ADMIN",
      text: "Spoofed admin reply",
      createdAt: new Date(Date.now() - 700),
    })
  );
  // Admin can reply with ADMIN role
  await assertSucceeds(
    adminDb.collection("support_tickets").doc("t_alice").collection("messages").doc("m_admin").set({
      ticketId: "t_alice",
      ticketOwnerId: ALICE_UID,
      senderId: ADMIN_UID,
      senderRole: "ADMIN",
      text: "وصلتني المشكلة وهنضيف الموديل في التحديث الجاي",
      createdAt: new Date(Date.now() - 600),
    })
  );
  // Alice can query her own messages; Bob cannot read/write Alice's chat thread
  await assertSucceeds(
    aliceDb.collection("support_tickets").doc("t_alice").collection("messages")
      .where("ticketOwnerId", "==", ALICE_UID).get()
  );
  await assertFails(
    bobDb.collection("support_tickets").doc("t_alice").collection("messages")
      .where("ticketOwnerId", "==", ALICE_UID).get()
  );
  await assertFails(
    bobDb.collection("support_tickets").doc("t_alice").collection("messages").doc("m_bob").set({
      ticketId: "t_alice",
      ticketOwnerId: ALICE_UID,
      senderId: BOB_UID,
      senderRole: "USER",
      text: "Intruder",
      createdAt: new Date(Date.now() - 500),
    })
  );

  // Admin can list all tickets, mark resolved with note, and delete
  await assertSucceeds(adminDb.collection("support_tickets").get());
  await assertSucceeds(
    adminDb.collection("support_tickets").doc("t_alice").update({
      status: "RESOLVED",
      adminNote: "تمت إضافة دعم الموديل",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertSucceeds(adminDb.collection("support_tickets").doc("t_alice").delete());
});

test("Support config: public get for 'support' only; admin-only writes", async () => {
  const past = new Date(Date.now() - 5000);
  const adminDb = adminContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  await assertSucceeds(
    adminDb.collection("app_config").doc("support").set({
      whatsappEnabled: true,
      whatsappNumber: "201012345678",
      updatedBy: ADMIN_UID,
      updatedAt: past,
    })
  );
  await assertSucceeds(unauthDb.collection("app_config").doc("support").get());
  await assertFails(aliceDb.collection("app_config").doc("support").update({
    whatsappNumber: "201099999999",
    updatedBy: ALICE_UID,
    updatedAt: new Date(Date.now() - 1000),
  }));
});

test("Ad banner imageBase64 and app_config/update: enforce size/URL/admin checks", async () => {
  const past = new Date(Date.now() - 5000);
  const adminDb = adminContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  // Valid compressed imageBase64 accepted
  await assertSucceeds(
    adminDb.collection("ad_banners").doc("current").set({
      title: "بانر مرفوع من الهاتف",
      description: "عرض مميز",
      imageUrl: "",
      imageBase64: "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
      targetUrl: "https://example.com/promo",
      ctaLabel: "اعرف أكثر",
      active: true,
      updatedBy: ADMIN_UID,
      updatedAt: past,
    })
  );

  // Oversized imageBase64 rejected (> 450000 chars)
  await assertFails(
    adminDb.collection("ad_banners").doc("too_big").set({
      title: "Too big",
      imageBase64: "A".repeat(450001),
      active: true,
      updatedBy: ADMIN_UID,
      updatedAt: past,
    })
  );

  // Admin creates app_config/update
  await assertSucceeds(
    adminDb.collection("app_config").doc("update").set({
      enabled: true,
      latestVersionCode: 2,
      latestVersionName: "1.1",
      message: "تحديث جديد يتضمن تحسينات في الأداء",
      downloadUrl: "https://example.com/app-v1.1.apk",
      forceUpdate: false,
      updatedBy: ADMIN_UID,
      updatedAt: past,
    })
  );

  // Public can read app_config/update
  await assertSucceeds(unauthDb.collection("app_config").doc("update").get());

  // Non-admin cannot read unknown app_config doc or write update config
  await assertFails(unauthDb.collection("app_config").doc("secrets").get());
  await assertFails(
    aliceDb.collection("app_config").doc("update").update({
      latestVersionCode: 99,
      updatedBy: ALICE_UID,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Unsafe non-https downloadUrl rejected
  await assertFails(
    adminDb.collection("app_config").doc("update").update({
      downloadUrl: "http://insecure.example.com/app.apk",
      updatedBy: ADMIN_UID,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Invalid latestVersionCode rejected
  await assertFails(
    adminDb.collection("app_config").doc("update").update({
      latestVersionCode: 0,
      updatedBy: ADMIN_UID,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Multi-banner placements, sizing & video fields: validate bounds and combined media cap", async () => {
  const past = new Date(Date.now() - 5000);
  const adminDb = adminContext().firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  // Valid image banner on WIFI tab with custom height & FIT scale
  await assertSucceeds(
    adminDb.collection("ad_banners").doc("ad_wifi_1").set({
      title: "عرض الواي فاي",
      mediaType: "IMAGE",
      placement: "WIFI",
      displayHeightDp: 200,
      contentScaleMode: "FIT",
      imageBase64: "iVBORw0KGgoAAAANSUhEUg==",
      active: true,
      updatedBy: ADMIN_UID,
      updatedAt: past,
    })
  );

  // Valid video banner with direct https URL on DASHBOARD_TOP
  await assertSucceeds(
    adminDb.collection("ad_banners").doc("ad_vid_1").set({
      title: "إعلان فيديو",
      mediaType: "VIDEO",
      placement: "DASHBOARD_TOP",
      displayHeightDp: 180,
      contentScaleMode: "CROP",
      videoUrl: "https://example.com/promo.mp4",
      active: true,
      updatedBy: ADMIN_UID,
      updatedAt: past,
    })
  );

  // Public query returns active banners list
  await assertSucceeds(unauthDb.collection("ad_banners").where("active", "==", true).get());

  // Reject invalid placement
  await assertFails(
    adminDb.collection("ad_banners").doc("bad_place").set({
      title: "Bad place",
      placement: "UNKNOWN_SLOT",
      active: true,
      updatedBy: ADMIN_UID,
      updatedAt: past,
    })
  );

  // Reject out-of-range displayHeightDp
  await assertFails(
    adminDb.collection("ad_banners").doc("bad_height").set({
      title: "Bad height",
      displayHeightDp: 500,
      active: true,
      updatedBy: ADMIN_UID,
      updatedAt: past,
    })
  );

  // Reject insecure http:// videoUrl
  await assertFails(
    adminDb.collection("ad_banners").doc("bad_video_url").set({
      title: "Bad video",
      mediaType: "VIDEO",
      videoUrl: "http://example.com/insecure.mp4",
      active: true,
      updatedBy: ADMIN_UID,
      updatedAt: past,
    })
  );

  // Reject combined imageBase64 + videoBase64 > 800000 chars
  await assertFails(
    adminDb.collection("ad_banners").doc("too_heavy").set({
      title: "Heavy",
      mediaType: "VIDEO",
      imageBase64: "A".repeat(400000),
      videoBase64: "B".repeat(450000),
      active: true,
      updatedBy: ADMIN_UID,
      updatedAt: past,
    })
  );

  // Accept lightweight PDF attachment on app_config/update
  await assertSucceeds(
    adminDb.collection("app_config").doc("update").set({
      enabled: true,
      latestVersionCode: 3,
      latestVersionName: "1.2",
      message: "اقرأ ملف التغييرات",
      downloadUrl: "https://github.com/mosharf104-png/My-Router/releases/latest",
      guidePdfName: "notes.pdf",
      guidePdfUrl: "",
      guidePdfBase64: "JVBERi0xLjQK",
      forceUpdate: false,
      updatedBy: ADMIN_UID,
      updatedAt: past,
    })
  );

  // Reject oversized PDF attachment (> 700000 chars)
  await assertFails(
    adminDb.collection("app_config").doc("update").update({
      guidePdfBase64: "P".repeat(700001),
      updatedBy: ADMIN_UID,
      updatedAt: new Date(Date.now() - 500),
    })
  );
});
