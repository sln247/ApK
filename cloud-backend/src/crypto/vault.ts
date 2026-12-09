import crypto from "node:crypto";
import net from "node:net";

const VAULT_PREFIX = "v1";

/**
 * Resolves a 32-byte AES-256-GCM key strictly from CLOUD_CONNECT_MASTER_KEY.
 * Fails closed if unset or weak so credentials are never encrypted with a hardcoded fallback.
 */
export function resolveMasterKey(rawKey = process.env.CLOUD_CONNECT_MASTER_KEY): Buffer {
  const trimmed = (rawKey || "").trim();
  if (!trimmed) {
    throw new Error(
      "CLOUD_CONNECT_MASTER_KEY is not configured in the server environment."
    );
  }
  if (/^[a-fA-F0-9]{64}$/.test(trimmed)) {
    return Buffer.from(trimmed, "hex");
  }
  const b64 = Buffer.from(trimmed, "base64");
  if (b64.length === 32) {
    return b64;
  }
  if (Buffer.byteLength(trimmed, "utf8") >= 32) {
    return crypto.createHash("sha256").update(trimmed, "utf8").digest();
  }
  throw new Error(
    "CLOUD_CONNECT_MASTER_KEY must be 64 hex chars, 32-byte base64, or >= 32 chars."
  );
}

export function isMasterKeyConfigured(rawKey = process.env.CLOUD_CONNECT_MASTER_KEY): boolean {
  try {
    resolveMasterKey(rawKey);
    return true;
  } catch {
    return false;
  }
}

export function encryptVaultSecret(plaintext: string, rawKey?: string): string {
  if (!plaintext || plaintext.length < 1) {
    throw new Error("Cannot encrypt empty secret payload.");
  }
  const key = resolveMasterKey(rawKey);
  const iv = crypto.randomBytes(12);
  const cipher = crypto.createCipheriv("aes-256-gcm", key, iv);
  const encrypted = Buffer.concat([
    cipher.update(plaintext, "utf8"),
    cipher.final(),
  ]);
  const tag = cipher.getAuthTag();
  return [
    VAULT_PREFIX,
    iv.toString("hex"),
    tag.toString("hex"),
    encrypted.toString("hex"),
  ].join(":");
}

export function decryptVaultSecret(encoded: string, rawKey?: string): string {
  const parts = encoded.split(":");
  if (parts.length !== 4 || parts[0] !== VAULT_PREFIX) {
    throw new Error("Invalid encrypted vault format.");
  }
  const [, ivHex, tagHex, dataHex] = parts;
  const key = resolveMasterKey(rawKey);
  const iv = Buffer.from(ivHex, "hex");
  const tag = Buffer.from(tagHex, "hex");
  const ciphertext = Buffer.from(dataHex, "hex");
  if (iv.length !== 12 || tag.length !== 16) {
    throw new Error("Invalid vault IV or authentication tag.");
  }
  const decipher = crypto.createDecipheriv("aes-256-gcm", key, iv);
  decipher.setAuthTag(tag);
  const decrypted = Buffer.concat([decipher.update(ciphertext), decipher.final()]);
  return decrypted.toString("utf8");
}

function isPrivateOrReservedIpv4(ip: string): boolean {
  const octets = ip.split(".").map((n) => Number.parseInt(n, 10));
  if (octets.length !== 4 || octets.some((n) => Number.isNaN(n) || n < 0 || n > 255)) {
    return true;
  }
  const [a, b] = octets;
  if (a === 0 || a === 10 || a === 127) return true;
  if (a === 169 && b === 254) return true;
  if (a === 172 && b >= 16 && b <= 31) return true;
  if (a === 192 && b === 168) return true;
  if (a === 100 && b >= 64 && b <= 127) return true; // CGNAT
  return false;
}

function isPrivateOrReservedIpv6(ip: string): boolean {
  const lower = ip.toLowerCase();
  if (lower === "::1" || lower === "::") return true;
  if (lower.startsWith("fe80:") || lower.startsWith("fc") || lower.startsWith("fd")) {
    return true;
  }
  if (lower.startsWith("::ffff:")) {
    return isPrivateOrReservedIpv4(lower.slice(7));
  }
  return false;
}

/**
 * Validates that an ISP Panel URL uses HTTPS and targets a public/routable endpoint
 * (never loopback, private network, or link-local metadata IP).
 */
export function assertSafePanelUrl(rawUrl: string): URL {
  const trimmed = rawUrl.trim();
  const parsed = new URL(trimmed);
  if (parsed.protocol !== "https:") {
    throw new Error("ISP Panel URL must use HTTPS.");
  }
  if (parsed.username || parsed.password) {
    throw new Error("Credentials must not be embedded in the Panel URL.");
  }
  const host = parsed.hostname.toLowerCase();
  if (!host || host === "localhost" || host.endsWith(".local") || host.endsWith(".internal")) {
    throw new Error("Private or loopback hostnames are not permitted.");
  }
  const ipVersion = net.isIP(host);
  if (ipVersion === 4 && isPrivateOrReservedIpv4(host)) {
    throw new Error("Private or metadata IPv4 addresses are not permitted.");
  }
  if (ipVersion === 6 && isPrivateOrReservedIpv6(host)) {
    throw new Error("Private or loopback IPv6 addresses are not permitted.");
  }
  return parsed;
}

export function sha256Hex(value: string): string {
  return crypto.createHash("sha256").update(value, "utf8").digest("hex");
}
