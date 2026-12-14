// SPDX-License-Identifier: AGPL-3.0-only
import { execFileSync } from "node:child_process";
import { mkdtempSync, readdirSync, rmSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { tmpdir } from "node:os";
import { gzipSync } from "node:zlib";
import { describe, expect, it } from "vitest";
import { fileURLToPath } from "node:url";

const script = fileURLToPath(new URL("../scripts/build-index.mjs", import.meta.url));
const defaultPacks = fileURLToPath(new URL("../../../core/Sources/CouchSubsCore/Resources/packs/", import.meta.url));

// Paketler depoda değil (özel R2, scripts/fetch-packs.py); inmemişse depo klasörü testi atlanır.
const havePacks = readdirSync(defaultPacks).some(name => name.endsWith(".json.gz"));

describe("build-index.mjs", () => {
  it.skipIf(!havePacks)("uses the repository pack folder when no directory argument is supplied", () => {
    const expectedCount = readdirSync(defaultPacks).filter(name => name.endsWith(".json.gz")).length;
    expect(expectedCount).toBeGreaterThan(0);

    const output = execFileSync(process.execPath, [script], { encoding: "utf8" });
    const result = JSON.parse(output);

    expect(result.packs).toHaveLength(expectedCount);
  });
});

it("refuses an empty release index when private pack archives were never downloaded", () => {
  const dir = mkdtempSync(join(tmpdir(), "couchsubs-index-empty-"));
  try {
    writeFileSync(join(dir, "README.md"), "Packs are fetched separately from private R2.");
    expect(() => execFileSync(process.execPath, [script, dir, "7"], {
      encoding: "utf8", stdio: ["ignore", "pipe", "pipe"],
    })).toThrow();
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

it("still builds an index for a valid local pack archive", () => {
  const dir = mkdtempSync(join(tmpdir(), "couchsubs-index-valid-"));
  try {
    writeFileSync(join(dir, "sample-game.json.gz"), gzipSync(Buffer.from(JSON.stringify({
      format: 2, id: "sample-game", title: "Sample Game", entries: { "0123456789abcdef": "Example" },
    }))));
    const output = JSON.parse(execFileSync(process.execPath, [script, dir, "7"], { encoding: "utf8" }));
    expect(output.packs).toHaveLength(1);
    expect(output.packs[0]).toMatchObject({ id: "sample-game", entries: 1, version: 7 });
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

it.each(["invalid", "-1", "1.5", "Infinity"])("refuses invalid pack index version %s", (version) => {
  expect(() => execFileSync(process.execPath, [script, defaultPacks, version], {
    encoding: "utf8", stdio: ["ignore", "pipe", "pipe"],
  })).toThrow();
});

it("refuses an index whose advertised pack ID does not match its downloadable filename", () => {

  const dir = mkdtempSync(join(tmpdir(), "couchsubs-index-test-"));
  try {
    writeFileSync(join(dir, "expected-id.json.gz"), gzipSync(Buffer.from(JSON.stringify({
      format: 2, id: "different-id", title: "Mismatch", entries: { abcd: "Example" },
    }))));
    expect(() => execFileSync(process.execPath, [script, dir, "7"], {
      encoding: "utf8", stdio: ["ignore", "pipe", "pipe"],
    })).toThrow();
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

it.each([
  ["no translated entries", {}],
  ["non-string translated entry", { abc: 42 }],
  ["blank translated entry", { abc: "   " }],
])("refuses format-2 archives with unusable translations (%s)", (_label, entries) => {
  const dir = mkdtempSync(join(tmpdir(), "couchsubs-invalid-archive-"));
  try {
    writeFileSync(join(dir, "game.json.gz"), gzipSync(Buffer.from(JSON.stringify({
      format: 2, id: "game", title: "Game", entries,
    }))));
    expect(() => execFileSync(process.execPath, [script, dir, "7"], {
      encoding: "utf8", stdio: ["ignore", "pipe", "pipe"],
    })).toThrow();
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

it.each([
  ["short full-line hash", { abc: "Text" }, {}],
  ["non-hex full-line hash", { zzzzzzzzzzzzzzzz: "Text" }, {}],
  ["invalid fragment hash", { "0000000000000001": "Text" }, { notahash: "Fragment" }],
  ["blank fragment", { "0000000000000001": "Text" }, { "0000000000000002": "   " }],
])("refuses format-2 subtitle hashes or unusable fragments (%s)", (_label, entries, segments) => {
  const dir = mkdtempSync(join(tmpdir(), "couchsubs-invalid-hash-"));
  try {
    writeFileSync(join(dir, "game.json.gz"), gzipSync(Buffer.from(JSON.stringify({
      format: 2, id: "game", title: "Game", entries, segments,
    }))));
    expect(() => execFileSync(process.execPath, [script, dir, "7"], {
      encoding: "utf8", stdio: ["ignore", "pipe", "pipe"],
    })).toThrow();
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

it("keeps valid full-line and fragment hashes available for clients", () => {
  const dir = mkdtempSync(join(tmpdir(), "couchsubs-valid-hash-"));
  try {
    writeFileSync(join(dir, "game.json.gz"), gzipSync(Buffer.from(JSON.stringify({
      format: 2, id: "game", title: "Game",
      entries: { "0123456789abcdef": "Translation" },
      segments: { "fedcba9876543210": "Fragment" },
    }))));
    const index = JSON.parse(execFileSync(process.execPath, [script, dir, "7"], { encoding: "utf8" }));
    expect(index.packs).toHaveLength(1);
    expect(index.packs[0].entries).toBe(1);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

it.each([
  ["invalid characters in package ID", "invalid_name", { format: 2, id: "invalid_name", title: "Game", entries: { abc: "Text" } }],
  ["blank package title", "valid-game", { format: 2, id: "valid-game", title: " ", entries: { abc: "Text" } }],
  ["non-object subtitle entries", "valid-game", { format: 2, id: "valid-game", title: "Game", entries: "not a map" }],
])("does not generate an index rejected by the pack API: %s", (_label, id, manifest) => {
  const dir = mkdtempSync(join(tmpdir(), "couchsubs-invalid-index-"));
  try {
    writeFileSync(join(dir, id + ".json.gz"), gzipSync(Buffer.from(JSON.stringify(manifest))));
    expect(() => execFileSync(process.execPath, [script, dir, "7"], {
      encoding: "utf8", stdio: ["ignore", "pipe", "pipe"],
    })).toThrow();
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

it("lists a known-lines archive apart from the packs, with its key count", () => {
  const dir = mkdtempSync(join(tmpdir(), "couchsubs-index-known-"));
  try {
    const keys = Buffer.alloc(16);
    keys.writeBigUInt64LE(1n, 0);
    keys.writeBigUInt64LE(2n, 8);
    writeFileSync(join(dir, "sample-game.json.gz"), gzipSync(Buffer.from(JSON.stringify({
      format: 2, id: "sample-game", title: "Sample Game", entries: { "0123456789abcdef": "Example" },
    }))));
    writeFileSync(join(dir, "sample-game-known.json.gz"), gzipSync(Buffer.from(JSON.stringify({
      format: 1, kind: "known", id: "sample-game-known", title: "Sample Game (known lines)", count: 2,
      keys: keys.toString("base64"),
    }))));
    const output = JSON.parse(execFileSync(process.execPath, [script, dir, "7"], { encoding: "utf8" }));
    // Paket listesinde olsaydı eski uygulamalar kullanamayacakları kümeyi indirirdi.
    expect(output.packs.map((pack) => pack.id)).toEqual(["sample-game"]);
    expect(output.known).toEqual([expect.objectContaining({ id: "sample-game-known", entries: 2, version: 7 })]);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

it.each([
  ["key count mismatch", { format: 1, kind: "known", id: "bad-known", count: 3, keys: Buffer.alloc(16).toString("base64") }],
  ["no keys", { format: 1, kind: "known", id: "bad-known", count: 0, keys: "" }],
  ["subtitle pack using the reserved suffix", { format: 2, id: "bad-known", entries: { "0123456789abcdef": "Örnek" } }],
])("refuses an invalid known-lines archive (%s)", (_label, archive) => {
  const dir = mkdtempSync(join(tmpdir(), "couchsubs-index-known-bad-"));
  try {
    writeFileSync(join(dir, "bad-known.json.gz"), gzipSync(Buffer.from(JSON.stringify(archive))));
    expect(() => execFileSync(process.execPath, [script, dir, "7"], {
      encoding: "utf8", stdio: ["ignore", "pipe", "pipe"],
    })).toThrow();
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});
