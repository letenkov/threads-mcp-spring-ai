// Only the Java child receives these values. The tunnel cannot bootstrap or exchange a token.
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { parseEnv } from "node:util";

export function liveSettings(file) {
  const fd = fs.openSync(file, fs.constants.O_RDONLY | fs.constants.O_NOFOLLOW | fs.constants.O_NONBLOCK);
  let config;
  try {
    const stat = fs.fstatSync(fd);
    assert(stat.isFile() && stat.uid === process.getuid() && (stat.mode & 0o077) === 0);
    config = parseEnv(fs.readFileSync(fd, "utf8"));
  } finally {
    fs.closeSync(fd);
  }
  assert((config.THREADS_TOKEN_SHARED_ENABLED ?? "false") === "false", "Shared tokens require local STDIO");
  const enabled = config.THREADS_TOKEN_MANAGEMENT_ENABLED ?? "false";
  assert(["true", "false"].includes(enabled));
  const owner = config.THREADS_USER_ID || "";
  assert(/^\d{0,32}$/.test(owner));
  if (enabled === "false") {
    assert(/^[!-~]+$/.test(config.THREADS_ACCESS_TOKEN || ""));
    return { THREADS_USER_ID: owner, THREADS_ACCESS_TOKEN: config.THREADS_ACCESS_TOKEN };
  }
  assert(owner && config.THREADS_TOKEN_STORAGE_TYPE === "file");
  assert(path.isAbsolute(config.THREADS_TOKEN_STORAGE_PATH));
  const settings = { THREADS_USER_ID: owner, THREADS_TOKEN_MANAGEMENT_ENABLED: "true",
    THREADS_TOKEN_STORAGE_TYPE: "file", THREADS_TOKEN_STORAGE_PATH: config.THREADS_TOKEN_STORAGE_PATH };
  for (const key of ["THREADS_TOKEN_AUTO_REFRESH_ENABLED", "THREADS_TOKEN_REFRESH_THRESHOLD_DAYS",
    "THREADS_TOKEN_REFRESH_CHECK_INTERVAL", "THREADS_TOKEN_WARNING_INTERVALS"]) {
    if (config[key] !== undefined) settings[key] = config[key];
  }
  return settings;
}
