import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import test from "node:test";
import { liveSettings } from "../examples/threads-live-settings.mjs";

function settings(t, text) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "threads-settings-"));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const file = path.join(dir, "settings");
  fs.writeFileSync(file, text, { mode: 0o600 });
  return file;
}

test("manual Java child receives only token and owner", (t) => {
  const file = settings(t, "THREADS_ACCESS_TOKEN=fixture\nTHREADS_USER_ID=42\nTHREADS_WRITE_ENABLED=true\n");
  assert.deepEqual(liveSettings(file), { THREADS_USER_ID: "42", THREADS_ACCESS_TOKEN: "fixture" });
});

test("managed Java child receives only storage and schedule settings", (t) => {
  const file = settings(t, `THREADS_TOKEN_MANAGEMENT_ENABLED=true
THREADS_USER_ID=42
THREADS_TOKEN_STORAGE_TYPE=file
THREADS_TOKEN_STORAGE_PATH=/private/fixture/token.json
THREADS_TOKEN_AUTO_REFRESH_ENABLED=true
THREADS_TOKEN_KIND=short
THREADS_ACCESS_TOKEN=fixture
THREADS_APP_SECRET=fixture
THREADS_WRITE_ENABLED=true
JAVA_TOOL_OPTIONS=ignored`);
  assert.deepEqual(liveSettings(file), {
    THREADS_USER_ID: "42",
    THREADS_TOKEN_MANAGEMENT_ENABLED: "true",
    THREADS_TOKEN_STORAGE_TYPE: "file",
    THREADS_TOKEN_STORAGE_PATH: "/private/fixture/token.json",
    THREADS_TOKEN_AUTO_REFRESH_ENABLED: "true",
  });
});

test("invalid managed configuration cannot fall back to manual mode", (t) => {
  const file = settings(t, "THREADS_TOKEN_MANAGEMENT_ENABLED=true\nTHREADS_ACCESS_TOKEN=fixture");
  assert.throws(() => liveSettings(file));
});

test("HTTP rejects shared STDIO settings before selecting a token source", (t) => {
  const file = settings(t, "THREADS_TOKEN_SHARED_ENABLED=true\nTHREADS_ACCESS_TOKEN=fixture");
  assert.throws(() => liveSettings(file), /Shared tokens require local STDIO/);
});

test("shared files and symlinks are rejected", (t) => {
  const file = settings(t, "THREADS_ACCESS_TOKEN=fixture");
  fs.chmodSync(file, 0o644);
  assert.throws(() => liveSettings(file));
  fs.chmodSync(file, 0o600);
  fs.symlinkSync(file, file + ".link");
  assert.throws(() => liveSettings(file + ".link"));
});
