import test from "node:test";
import assert from "node:assert/strict";
import { isPublicRoutableAddress } from "./networkGuard.js";

test("rejects private, loopback, link-local, documentation and multicast IPv4", () => {
  for (const ip of ["10.0.0.1","127.0.0.1","169.254.169.254","172.16.0.1","192.168.1.1","100.64.0.1","198.18.0.1","203.0.113.4","224.0.0.1"]) {
    assert.equal(isPublicRoutableAddress(ip), false, ip);
  }
});
test("accepts ordinary public addresses", () => {
  assert.equal(isPublicRoutableAddress("1.1.1.1"), true);
  assert.equal(isPublicRoutableAddress("8.8.8.8"), true);
});
test("rejects private and special IPv6 ranges", () => {
  for (const ip of ["::","::1","fc00::1","fd00::1","fe80::1","ff02::1","2001:db8::1"]) {
    assert.equal(isPublicRoutableAddress(ip), false, ip);
  }
});
