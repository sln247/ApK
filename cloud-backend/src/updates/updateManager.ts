import { FieldValue, Firestore } from "firebase-admin/firestore";
import { assertSafePanelUrl } from "../crypto/vault";

export type SupportedAppId = "rocket_isp_manager" | "rocket_care";
export type ReleaseStatus = "ACTIVE" | "ARCHIVED" | "ROLLED_BACK" | "DISABLED";

export interface PublishUpdateInput {
  appId: string;
  versionCode: number;
  versionName: string;
  releaseTag?: string;
  apkDownloadUrl?: string;
  apkSha256?: string;
  apkSizeBytes?: number;
  signingCertSha256?: string;
  releaseNotes?: string;
  mandatory?: boolean;
  minSupportedVersionCode?: number;
  deliveryMode?: "DIRECT_HTTPS" | "FIRESTORE_CHUNKS";
  packageBundleId?: string;
  chunkCount?: number;
  actorUid?: string;
  isRollback?: boolean;
  rollbackFromVersionCode?: number;
  rollbackTargetVersionId?: string;
}

export interface RollbackInput {
  appId: string;
  targetVersionId?: string;
  newVersionCode?: number;
  newVersionName?: string;
  newReleaseTag?: string;
  newApkDownloadUrl?: string;
  newApkSha256?: string;
  signingCertSha256?: string;
  mandatory?: boolean;
  reason?: string;
  actorUid: string;
}

export interface UpdateStatusInput {
  appId: string;
  releaseStatus?: ReleaseStatus;
  mandatory?: boolean;
  minSupportedVersionCode?: number;
  actorUid: string;
}

export interface PublicUpdatePayload {
  appId: SupportedAppId;
  appName: string;
  packageName: string;
  versionCode: number;
  versionName: string;
  releaseTag: string;
  apkDownloadUrl: string;
  apkSha256: string;
  apkSizeBytes: number;
  signingCertSha256: string;
  releaseNotes: string;
  mandatory: boolean;
  minSupportedVersionCode: number;
  releaseDateMs: number;
  releaseStatus: ReleaseStatus;
  deliveryMode: "DIRECT_HTTPS" | "FIRESTORE_CHUNKS";
  packageBundleId: string;
  chunkCount: number;
  rollbackInfo: {
    isRollback: boolean;
    rollbackFromVersionCode: number;
    lastStableVersionCode: number;
    lastStableVersionName: string;
    requiresHigherVersionBuild: boolean;
    guidance: string;
  };
}

export function isSupportedAppId(raw: string): raw is SupportedAppId {
  return raw === "rocket_isp_manager" || raw === "rocket_care";
}

export function getAppIdentity(appId: SupportedAppId): { appName: string; packageName: string; tagPrefix: string } {
  if (appId === "rocket_care") {
    return {
      appName: "Rocket Care",
      packageName: "com.rocketisp.customer",
      tagPrefix: "care-v",
    };
  }
  return {
    appName: "Rocket ISP Manager",
    packageName: "com.rocketisp.manager",
    tagPrefix: "manager-v",
  };
}

export function formatVersionDocId(versionCode: number): string {
  return `v_${String(Math.max(1, Math.trunc(versionCode))).padStart(6, "0")}`;
}

export function normalizeSha256Hex(raw: unknown): string {
  if (typeof raw !== "string") return "";
  const cleaned = raw.replace(/:/g, "").trim().toLowerCase();
  if (!cleaned) return "";
  if (!/^[a-f0-9]{64}$/.test(cleaned)) {
    throw new Error("SHA-256 fingerprint/checksum must be 64 hexadecimal characters.");
  }
  return cleaned;
}

export function compareSemverTuple(candidate: string, baseline: string): number {
  const parseNums = (raw: string): number[] =>
    (String(raw || "").match(/\d+/g) || []).map((n) => Number.parseInt(n, 10)).filter(Number.isFinite);
  const a = parseNums(candidate);
  const b = parseNums(baseline);
  if (a.length === 0 || b.length === 0) return 0;
  const maxLen = Math.max(a.length, b.length);
  for (let i = 0; i < maxLen; i += 1) {
    const av = a[i] ?? 0;
    const bv = b[i] ?? 0;
    if (av !== bv) return av > bv ? 1 : -1;
  }
  return 0;
}

export class UpdateManager {
  constructor(private readonly db: Firestore) {}

  private appDocRef(appId: SupportedAppId) {
    return this.db.collection("app_releases").doc(appId);
  }

  private versionsCol(appId: SupportedAppId) {
    return this.appDocRef(appId).collection("versions");
  }

  private currentConfigRef(appId: SupportedAppId) {
    return this.appDocRef(appId).collection("config").doc("current");
  }

  private rollbackConfigRef(appId: SupportedAppId) {
    return this.appDocRef(appId).collection("config").doc("rollback");
  }

  async getPublicCurrentUpdate(appId: SupportedAppId): Promise<{
    available: boolean;
    releaseStatus: ReleaseStatus | "UNPUBLISHED";
    release: PublicUpdatePayload | null;
  }> {
    const [currentSnap, rollbackSnap, legacySnap] = await Promise.all([
      this.currentConfigRef(appId).get(),
      this.rollbackConfigRef(appId).get(),
      this.appDocRef(appId).get(),
    ]);

    const source = currentSnap.exists ? currentSnap.data() : legacySnap.exists ? legacySnap.data() : undefined;
    if (!source || typeof source.versionCode !== "number") {
      return { available: false, releaseStatus: "UNPUBLISHED", release: null };
    }

    const identity = getAppIdentity(appId);
    const status = (String(source.releaseStatus || "ACTIVE").toUpperCase() as ReleaseStatus) || "ACTIVE";
    const rollbackData = rollbackSnap.exists ? rollbackSnap.data() || {} : {};

    if (status === "DISABLED") {
      return { available: false, releaseStatus: "DISABLED", release: null };
    }

    const release: PublicUpdatePayload = {
      appId,
      appName: String(source.appName || identity.appName),
      packageName: String(source.packageName || identity.packageName),
      versionCode: Number(source.versionCode),
      versionName: String(source.versionName || "1.0.0"),
      releaseTag: String(source.releaseTag || `${identity.tagPrefix}${source.versionName || "1.0.0"}`),
      apkDownloadUrl: String(source.apkDownloadUrl || ""),
      apkSha256: String(source.apkSha256 || ""),
      apkSizeBytes: Number(source.apkSizeBytes || 0),
      signingCertSha256: String(source.signingCertSha256 || ""),
      releaseNotes: String(source.releaseNotes || ""),
      mandatory: Boolean(source.mandatory ?? source.isMandatory ?? false),
      minSupportedVersionCode: Number(source.minSupportedVersionCode || 0),
      releaseDateMs: Number(source.releaseDateMs || 0),
      releaseStatus: status,
      deliveryMode: source.deliveryMode === "FIRESTORE_CHUNKS" ? "FIRESTORE_CHUNKS" : "DIRECT_HTTPS",
      packageBundleId: String(source.packageBundleId || ""),
      chunkCount: Number(source.chunkCount || 0),
      rollbackInfo: {
        isRollback: Boolean(source.isRollback || rollbackData.activeRollback || false),
        rollbackFromVersionCode: Number(source.rollbackFromVersionCode || rollbackData.rollbackFromVersionCode || 0),
        lastStableVersionCode: Number(rollbackData.lastStableVersionCode || 0),
        lastStableVersionName: String(rollbackData.lastStableVersionName || ""),
        requiresHigherVersionBuild: Boolean(rollbackData.requiresHigherVersionBuild || false),
        guidance: String(rollbackData.guidance || ""),
      },
    };

    return {
      available: true,
      releaseStatus: status,
      release,
    };
  }

  async getReleaseHistory(appId: SupportedAppId) {
    const [versionsSnap, currentSnap, rollbackSnap] = await Promise.all([
      this.versionsCol(appId).get(),
      this.currentConfigRef(appId).get(),
      this.rollbackConfigRef(appId).get(),
    ]);
    const versions = versionsSnap.docs
      .map((doc) => ({ versionId: doc.id, ...doc.data() }))
      .sort((a: Record<string, unknown>, b: Record<string, unknown>) => {
        return Number(b.versionCode || 0) - Number(a.versionCode || 0);
      });
    return {
      appId,
      current: currentSnap.exists ? currentSnap.data() : null,
      rollback: rollbackSnap.exists ? rollbackSnap.data() : null,
      versions,
    };
  }

  async getRollbackState(appId: SupportedAppId) {
    const history = await this.getReleaseHistory(appId);
    return {
      appId,
      current: history.current,
      rollback: history.rollback,
      eligibleTargets: history.versions.filter(
        (v: Record<string, unknown>) =>
          Number(v.versionCode || 0) !== Number((history.current as Record<string, unknown> | null)?.versionCode || 0)
      ),
    };
  }

  async publishRelease(input: PublishUpdateInput) {
    if (!isSupportedAppId(input.appId)) {
      throw new Error("Unsupported application ID. Expected rocket_isp_manager or rocket_care.");
    }
    const appId = input.appId;
    const identity = getAppIdentity(appId);
    const versionCode = Math.trunc(Number(input.versionCode));
    if (!Number.isFinite(versionCode) || versionCode < 1 || versionCode > 1_000_000) {
      throw new Error("versionCode must be an integer between 1 and 1,000,000.");
    }
    const versionName = String(input.versionName || "").trim().slice(0, 32);
    if (!versionName) {
      throw new Error("versionName is required.");
    }

    const deliveryMode = input.deliveryMode === "FIRESTORE_CHUNKS" ? "FIRESTORE_CHUNKS" : "DIRECT_HTTPS";
    const apkDownloadUrl = String(input.apkDownloadUrl || "").trim().slice(0, 512);
    if (deliveryMode === "DIRECT_HTTPS") {
      if (!apkDownloadUrl) {
        throw new Error("apkDownloadUrl is required for DIRECT_HTTPS releases.");
      }
      assertSafePanelUrl(apkDownloadUrl);
    }

    const apkSha256 = normalizeSha256Hex(input.apkSha256 || "");
    const signingCertSha256 = normalizeSha256Hex(input.signingCertSha256 || "");
    const releaseTag = String(input.releaseTag || `${identity.tagPrefix}${versionName}`).trim().slice(0, 64);
    const releaseNotes = String(input.releaseNotes || "").trim().slice(0, 2000);
    const apkSizeBytes = Math.max(0, Math.min(104_857_600, Math.trunc(Number(input.apkSizeBytes || 0))));
    const mandatory = Boolean(input.mandatory);
    const minSupportedVersionCode = Math.max(0, Math.trunc(Number(input.minSupportedVersionCode || 0)));
    const packageBundleId = String(input.packageBundleId || `rel_${versionCode}`).trim().slice(0, 64);
    const chunkCount = Math.max(0, Math.min(500, Math.trunc(Number(input.chunkCount || 0))));
    const actorUid = String(input.actorUid || "ci_pipeline").trim().slice(0, 128);
    const nowMs = Date.now();
    const versionId = formatVersionDocId(versionCode);

    const currentSnap = await this.currentConfigRef(appId).get();
    const prevCurrent = currentSnap.exists ? currentSnap.data() : null;
    if (prevCurrent && !input.isRollback) {
      const prevCode = Number(prevCurrent.versionCode || 0);
      if (versionCode < prevCode) {
        throw new Error(
          `Version regression blocked for ${appId}: versionCode (${versionCode}) is lower than active versionCode (${prevCode}). Publish a higher versionCode or use rollback.`
        );
      }
      const prevName = String(prevCurrent.versionName || "").trim();
      if (prevName && compareSemverTuple(versionName, prevName) < 0) {
        throw new Error(
          `Version name regression blocked for ${appId}: versionName (${versionName}) is older than active versionName (${prevName}). Publish a sequential versionName or use rollback.`
        );
      }
    }
    if (prevCurrent && Number(prevCurrent.versionCode || 0) !== versionCode) {
      const prevVersionId = formatVersionDocId(Number(prevCurrent.versionCode));
      await this.versionsCol(appId).doc(prevVersionId).set(
        {
          releaseStatus: "ARCHIVED",
          updatedAtMs: nowMs,
          updatedAt: FieldValue.serverTimestamp(),
        },
        { merge: true }
      );
      await this.rollbackConfigRef(appId).set(
        {
          appId,
          lastStableVersionId: prevVersionId,
          lastStableVersionCode: Number(prevCurrent.versionCode),
          lastStableVersionName: String(prevCurrent.versionName || ""),
          lastStableReleaseTag: String(prevCurrent.releaseTag || ""),
          activeRollback: Boolean(input.isRollback),
          rollbackFromVersionCode: Number(input.rollbackFromVersionCode || 0),
          requiresHigherVersionBuild: false,
          guidance: "",
          updatedAtMs: nowMs,
          updatedAt: FieldValue.serverTimestamp(),
        },
        { merge: true }
      );
    }

    const versionRecord = {
      versionId,
      appId,
      appName: identity.appName,
      packageName: identity.packageName,
      versionCode,
      versionName,
      releaseTag,
      apkDownloadUrl,
      apkSha256,
      apkSizeBytes,
      signingCertSha256,
      releaseNotes,
      mandatory,
      isMandatory: mandatory,
      minSupportedVersionCode,
      releaseDateMs: nowMs,
      releaseStatus: "ACTIVE" as ReleaseStatus,
      deliveryMode,
      packageBundleId,
      chunkCount,
      isRollback: Boolean(input.isRollback),
      rollbackFromVersionCode: Number(input.rollbackFromVersionCode || 0),
      rollbackTargetVersionId: String(input.rollbackTargetVersionId || ""),
      publishedByUid: actorUid,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    };

    const batch = this.db.batch();
    batch.set(this.versionsCol(appId).doc(versionId), versionRecord, { merge: true });
    batch.set(this.currentConfigRef(appId), versionRecord, { merge: true });
    batch.set(
      this.appDocRef(appId),
      {
        appId,
        appName: identity.appName,
        packageName: identity.packageName,
        versionCode,
        versionName,
        releaseNotes,
        deliveryMode,
        packageBundleId,
        chunkCount,
        apkSizeBytes,
        apkSha256,
        apkDownloadUrl,
        isMandatory: mandatory,
        publishedByUid: actorUid,
        createdAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      },
      { merge: true }
    );
    await batch.commit();

    return versionRecord;
  }

  async rollbackRelease(input: RollbackInput) {
    if (!isSupportedAppId(input.appId)) {
      throw new Error("Unsupported application ID.");
    }
    const appId = input.appId;
    const identity = getAppIdentity(appId);
    const currentSnap = await this.currentConfigRef(appId).get();
    const rollbackSnap = await this.rollbackConfigRef(appId).get();
    const current = currentSnap.exists ? currentSnap.data() : null;
    const currentCode = Number(current?.versionCode || 0);

    const requestedTargetId =
      String(input.targetVersionId || "").trim() ||
      String(rollbackSnap.data()?.lastStableVersionId || "").trim();
    if (!requestedTargetId) {
      throw new Error("No previous stable release found to roll back to.");
    }

    const targetSnap = await this.versionsCol(appId).doc(requestedTargetId).get();
    if (!targetSnap.exists) {
      throw new Error(`Rollback target version '${requestedTargetId}' does not exist in history.`);
    }
    const target = targetSnap.data()!;
    const nowMs = Date.now();

    if (current && Number(current.versionCode || 0) > 0) {
      await this.versionsCol(appId).doc(formatVersionDocId(Number(current.versionCode))).set(
        {
          releaseStatus: "ROLLED_BACK",
          updatedAtMs: nowMs,
          updatedAt: FieldValue.serverTimestamp(),
        },
        { merge: true }
      );
    }

    // Android forbids installing a lower versionCode over a higher installed versionCode.
    // If the caller provides a Rollback Build with newVersionCode > currentCode, publish it as a forward-version rollback build.
    const forwardCode = input.newVersionCode ? Math.trunc(Number(input.newVersionCode)) : 0;
    if (forwardCode > 0) {
      if (forwardCode <= currentCode) {
        throw new Error(
          `Android does not permit version downgrade (${forwardCode} <= ${currentCode}). Supply a Rollback Build versionCode greater than ${currentCode}.`
        );
      }
      const published = await this.publishRelease({
        appId,
        versionCode: forwardCode,
        versionName: String(input.newVersionName || `${target.versionName}-rollback`),
        releaseTag: String(input.newReleaseTag || `${identity.tagPrefix}${target.versionName}-rb${forwardCode}`),
        apkDownloadUrl: String(input.newApkDownloadUrl || target.apkDownloadUrl || ""),
        apkSha256: String(input.newApkSha256 || target.apkSha256 || ""),
        apkSizeBytes: Number(target.apkSizeBytes || 0),
        signingCertSha256: String(input.signingCertSha256 || target.signingCertSha256 || ""),
        releaseNotes: String(
          input.reason ||
            `Rollback release restoring v${target.versionName} (${target.versionCode}): ${target.releaseNotes || ""}`
        ).slice(0, 2000),
        mandatory: input.mandatory ?? true,
        deliveryMode: target.deliveryMode === "FIRESTORE_CHUNKS" ? "FIRESTORE_CHUNKS" : "DIRECT_HTTPS",
        packageBundleId: String(target.packageBundleId || ""),
        chunkCount: Number(target.chunkCount || 0),
        actorUid: input.actorUid,
        isRollback: true,
        rollbackFromVersionCode: currentCode,
        rollbackTargetVersionId: requestedTargetId,
      });
      return {
        mode: "FORWARD_ROLLBACK_BUILD",
        requiresHigherVersionBuild: false,
        activeRelease: published,
      };
    }

    const guidance =
      "Active pointer restored to previous stable version. Devices still on older versions will update safely; devices already on v" +
      `${currentCode} require a higher-versionCode Rollback Build from tag '${target.releaseTag || requestedTargetId}' due to Android signature/version rules.`;

    const restoredCurrent = {
      ...target,
      releaseStatus: "ACTIVE" as ReleaseStatus,
      isRollback: true,
      rollbackFromVersionCode: currentCode,
      rollbackTargetVersionId: requestedTargetId,
      updatedAt: FieldValue.serverTimestamp(),
    };

    const batch = this.db.batch();
    batch.set(this.versionsCol(appId).doc(requestedTargetId), restoredCurrent, { merge: true });
    batch.set(this.currentConfigRef(appId), restoredCurrent, { merge: true });
    batch.set(
      this.rollbackConfigRef(appId),
      {
        appId,
        activeRollback: true,
        rollbackFromVersionCode: currentCode,
        lastStableVersionId: requestedTargetId,
        lastStableVersionCode: Number(target.versionCode),
        lastStableVersionName: String(target.versionName || ""),
        lastStableReleaseTag: String(target.releaseTag || ""),
        requiresHigherVersionBuild: currentCode > Number(target.versionCode),
        guidance,
        reason: String(input.reason || "Admin server rollback"),
        actorUid: input.actorUid,
        updatedAtMs: nowMs,
        updatedAt: FieldValue.serverTimestamp(),
      },
      { merge: true }
    );
    batch.set(
      this.appDocRef(appId),
      {
        appId,
        appName: String(target.appName || identity.appName),
        packageName: String(target.packageName || identity.packageName),
        versionCode: Number(target.versionCode),
        versionName: String(target.versionName || "1.0.0"),
        releaseNotes: String(target.releaseNotes || ""),
        deliveryMode: target.deliveryMode === "FIRESTORE_CHUNKS" ? "FIRESTORE_CHUNKS" : "DIRECT_HTTPS",
        packageBundleId: String(target.packageBundleId || ""),
        chunkCount: Number(target.chunkCount || 0),
        apkSizeBytes: Number(target.apkSizeBytes || 0),
        apkSha256: String(target.apkSha256 || ""),
        apkDownloadUrl: String(target.apkDownloadUrl || ""),
        isMandatory: Boolean(input.mandatory ?? target.mandatory ?? false),
        publishedByUid: input.actorUid,
        updatedAt: FieldValue.serverTimestamp(),
      },
      { merge: true }
    );
    await batch.commit();

    return {
      mode: "POINTER_ROLLBACK",
      requiresHigherVersionBuild: currentCode > Number(target.versionCode),
      guidance,
      activeRelease: restoredCurrent,
    };
  }

  async updateReleaseStatus(input: UpdateStatusInput) {
    if (!isSupportedAppId(input.appId)) {
      throw new Error("Unsupported application ID.");
    }
    const appId = input.appId;
    const currentSnap = await this.currentConfigRef(appId).get();
    if (!currentSnap.exists) {
      throw new Error("No active release configured for this app yet.");
    }
    const current = currentSnap.data()!;
    const versionId = formatVersionDocId(Number(current.versionCode || 1));
    const nextStatus = input.releaseStatus || (current.releaseStatus as ReleaseStatus) || "ACTIVE";
    const nextMandatory = input.mandatory !== undefined ? Boolean(input.mandatory) : Boolean(current.mandatory ?? false);
    const nextMinSupported =
      input.minSupportedVersionCode !== undefined
        ? Math.max(0, Math.trunc(Number(input.minSupportedVersionCode)))
        : Number(current.minSupportedVersionCode || 0);

    const updates = {
      releaseStatus: nextStatus,
      mandatory: nextMandatory,
      isMandatory: nextMandatory,
      minSupportedVersionCode: nextMinSupported,
      updatedAt: FieldValue.serverTimestamp(),
    };

    const batch = this.db.batch();
    batch.set(this.currentConfigRef(appId), updates, { merge: true });
    batch.set(this.versionsCol(appId).doc(versionId), updates, { merge: true });
    if (nextStatus === "DISABLED") {
      batch.delete(this.appDocRef(appId));
    } else {
      batch.set(
        this.appDocRef(appId),
        {
          appId,
          appName: String(current.appName || getAppIdentity(appId).appName),
          packageName: String(current.packageName || getAppIdentity(appId).packageName),
          versionCode: Number(current.versionCode),
          versionName: String(current.versionName),
          releaseNotes: String(current.releaseNotes || ""),
          deliveryMode: current.deliveryMode === "FIRESTORE_CHUNKS" ? "FIRESTORE_CHUNKS" : "DIRECT_HTTPS",
          packageBundleId: String(current.packageBundleId || ""),
          chunkCount: Number(current.chunkCount || 0),
          apkSizeBytes: Number(current.apkSizeBytes || 0),
          apkSha256: String(current.apkSha256 || ""),
          apkDownloadUrl: String(current.apkDownloadUrl || ""),
          isMandatory: nextMandatory,
          publishedByUid: input.actorUid,
          updatedAt: FieldValue.serverTimestamp(),
        },
        { merge: true }
      );
    }
    await batch.commit();

    return {
      appId,
      versionCode: Number(current.versionCode),
      releaseStatus: nextStatus,
      mandatory: nextMandatory,
      minSupportedVersionCode: nextMinSupported,
    };
  }
}
