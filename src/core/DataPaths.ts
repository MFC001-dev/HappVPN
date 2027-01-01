import * as fs from "node:fs";
import * as path from "node:path";

/** All application-owned writable files live below the installation directory. */
export function dataDirectory(): string {
  return process.env.HAPPVPN_DATA_DIR || path.resolve("data");
}

export function prepareDataDirectory(directory: string, legacyDirectory?: string): void {
  fs.mkdirSync(directory, { recursive: true });
  // Check actual write access (access(W_OK) is not sufficient on every Windows ACL).
  const probe = path.join(directory, `.write-test-${process.pid}`);
  fs.writeFileSync(probe, "", { flag: "wx" });
  fs.unlinkSync(probe);
  const destination = path.join(directory, "store.json");
  const source = legacyDirectory && path.join(legacyDirectory, "store.json");
  if (!fs.existsSync(destination) && source && fs.existsSync(source)) {
    const parsed = JSON.parse(fs.readFileSync(source, "utf8"));
    if (!parsed || !Array.isArray(parsed.profiles)) throw new Error("Не удалось прочитать старые профили. Исходный файл сохранён: " + source);
    // Never overwrite profiles or remove the user's old data.
    fs.copyFileSync(source, destination, fs.constants.COPYFILE_EXCL);
  }
}
