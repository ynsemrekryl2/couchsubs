// SPDX-License-Identifier: AGPL-3.0-only
// Paket klasöründen (varsayılan: core/Sources/CouchSubsCore/Resources/packs) R2'ye yüklenecek index.json'u üretir.
// Kullanım: node scripts/build-index.mjs [paket-klasörü] [sürüm] > index.json
import { createHash } from "node:crypto";
import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { gunzipSync } from "node:zlib";

const dir = process.argv[2] ?? fileURLToPath(new URL("../../../core/Sources/CouchSubsCore/Resources/packs", import.meta.url));
const version = Number(process.argv[3] ?? Math.floor(Date.now() / 1000));
if (!Number.isSafeInteger(version) || version < 0) {
  throw new Error("Pack index version must be a nonnegative safe integer");
}

const all = readdirSync(dir)
  .filter((name) => name.endsWith(".json.gz"))
  .sort()
  .map((name) => {
    const data = readFileSync(join(dir, name));
    const parsed = JSON.parse(gunzipSync(data).toString("utf8"));
    const fileId = name.replace(/\.json\.gz$/, "");
    const id = parsed.id ?? fileId;
    // README'deki R2 yükleme döngüsü dosya adını kullanır, API ise indeks kimliğini.
    if (id !== fileId) throw new Error(`Pack ID ${id} does not match file ${name}`);
    // Keep the generated index compatible with the packs Worker validator.
    if (typeof id !== "string" || !/^[a-z0-9][a-z0-9-]{0,63}$/.test(id)) {
      throw new Error("Invalid pack ID");
    }
    const title = parsed.title ?? id;
    if (typeof title !== "string" || !title.trim()) throw new Error("Invalid pack title");
    const record = (v) => v && typeof v === "object" && !Array.isArray(v);
    // Bilinen satır kümesi (tools/packs/knownlines.py, uygulamalarda KnownLines): Türkçe yok, yalnız anahtarlar ve
    // bulanık imzalar. Kimlik "-known" ile biter; indeksin `known` listesine girer, `entries` = anahtar sayısı.
    if (parsed.kind === "known") {
      if (parsed.format !== 1 || !id.endsWith("-known")) throw new Error("Invalid known-lines archive");
      const keys = typeof parsed.keys === "string" ? Buffer.from(parsed.keys, "base64") : Buffer.alloc(0);
      if (!keys.length || keys.length % 8 !== 0 || keys.length / 8 !== parsed.count) {
        throw new Error("Invalid known-lines keys");
      }
      return { id, title, version, sha256: createHash("sha256").update(data).digest("hex"), size: data.length,
               entries: parsed.count, known: true };
    }
    if (id.endsWith("-known")) throw new Error("Pack IDs ending in -known are reserved for known-lines archives");
    if (parsed.format === 2 && !record(parsed.entries)) throw new Error("Invalid format 2 pack entries");
    const source = parsed.entries ?? parsed;
    if (!record(source)) throw new Error("Invalid pack entries");
    const entries = Object.keys(source).length;
    // The API rejects zero-entry metadata, and clients cannot load blank or
    // non-string subtitle values. Fail the release build before upload rather
    // than publishing an index that invalidates the entire pack listing.
    if (parsed.format === 2) {
      const validTranslations = (map) => record(map) && Object.entries(map).every(([key, value]) =>
        /^[0-9a-f]{16}$/i.test(key) && typeof value === "string" && value.trim());
      if (!entries || !validTranslations(source) || !validTranslations(parsed.segments ?? {})) {
        throw new Error("Invalid format 2 subtitle keys or translations");
      }
    }
    return { id, title, version, sha256: createHash("sha256").update(data).digest("hex"), size: data.length, entries };
  });

// Bilinen satır kümeleri ayrı listededir (GET /v1/known): paket listesini okuyan eski uygulamalar onları indirmez.
const packs = all.filter((pack) => !pack.known);
const known = all.filter((pack) => pack.known).map(({ known: _, ...set }) => set);

// Pack archives live in private R2 and are not checked into this repository.
// An empty local folder must not produce a publishable index: clients treat
// { packs: [] } as a request to remove all their downloaded game packs.
if (packs.length === 0) throw new Error("No game pack archives found; fetch the private packs before building index.json");

process.stdout.write(JSON.stringify(known.length ? { packs, known } : { packs }, null, 2) + "\n");
