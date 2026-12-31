import { lookup } from "node:dns/promises";
import net from "node:net";

function ipv4Number(ip: string): number[] {
  const parts = ip.split(".").map((part) => Number(part));
  if (parts.length !== 4 || parts.some((part) => !Number.isInteger(part) || part < 0 || part > 255)) {
    throw new Error("Invalid IPv4 address.");
  }
  return parts;
}

export function isPublicRoutableAddress(address: string): boolean {
  const version = net.isIP(address);
  if (version === 4) {
    const [a, b, c] = ipv4Number(address);
    if (a === 0 || a === 10 || a === 127 || a >= 224) return false;
    if (a === 100 && b >= 64 && b <= 127) return false;
    if (a === 169 && b === 254) return false;
    if (a === 172 && b >= 16 && b <= 31) return false;
    if (a === 192 && (b === 168 || (b === 0 && (c === 0 || c === 2)))) return false;
    if (a === 198 && (b === 18 || b === 19 || (b === 51 && c === 100))) return false;
    if (a === 203 && b === 0 && c === 113) return false;
    if (a === 255) return false;
    return true;
  }
  if (version === 6) {
    const ip = address.toLowerCase().split("%")[0];
    if (ip === "::" || ip === "::1") return false;
    if (ip.startsWith("fc") || ip.startsWith("fd") || ip.startsWith("fe8") ||
        ip.startsWith("fe9") || ip.startsWith("fea") || ip.startsWith("feb") ||
        ip.startsWith("ff") || ip.startsWith("2001:db8:")) return false;
    if (ip.startsWith("::ffff:")) return isPublicRoutableAddress(ip.slice(7));
    return true;
  }
  return false;
}

/**
 * Resolve every A/AAAA answer before allowing Chromium to request a host.
 * Fail closed on DNS errors, empty answers, or any private/reserved answer.
 */
export async function assertPublicHostResolution(hostname: string): Promise<void> {
  const host = hostname.replace(/^\[|\]$/g, "").toLowerCase();
  if (!host || host === "localhost" || host.endsWith(".localhost") ||
      host.endsWith(".local") || host.endsWith(".internal")) {
    throw new Error("Local/private hostnames are blocked.");
  }
  const literalVersion = net.isIP(host);
  if (literalVersion) {
    if (!isPublicRoutableAddress(host)) throw new Error("Private or reserved IP address is blocked.");
    return;
  }
  const answers = await lookup(host, { all: true, verbatim: true });
  if (answers.length === 0 || answers.some((answer) => !isPublicRoutableAddress(answer.address))) {
    throw new Error("Host resolves to a private, reserved, or non-routable address.");
  }
}
