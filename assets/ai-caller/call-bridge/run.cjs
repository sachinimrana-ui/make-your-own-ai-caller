// The AI now runs on the phone alone. This only starts its call helper again after the phone has been restarted:
// plug the phone into this computer for a minute. Keep it running, or start it at sign-in.
// With more than one phone connected, set ADB_SERIAL. For testing, set ONLY_NUMBER to the 10 last digits of the one number the AI may answer.
const { spawnSync } = require("node:child_process");
const { appendFileSync } = require("node:fs");
const adb = (...a) => spawnSync("adb", [...(process.env.ADB_SERIAL ? ["-s", process.env.ADB_SERIAL] : []), ...a], { windowsHide: true, timeout: 20_000, encoding: "utf8" });
const log = (s) => appendFileSync(__dirname + "/run.log", `${new Date().toLocaleString()} ${s}\n`);

const only = process.env.ONLY_NUMBER || "any";
if (!/^(any|[0-9]{10})$/.test(only)) throw new Error("ONLY_NUMBER must be 10 digits");
// How many helpers run on the phone; undefined if it is not plugged in. The brackets stop grep from finding itself.
function running() {
  const r = adb("shell", "ps -A -o ARGS | grep -c '[a]i-calls.sh'; true");
  return r.status === 0 ? r.stdout.trim() : undefined;
}

function check() {
  if (running() !== "0") return; // not plugged in, or already running
  for (const f of ["out/bridge.jar", "ai-calls.sh"]) if (adb("push", `${__dirname}/${f}`, "/data/local/tmp/").status !== 0) return log("copy to phone failed");
  adb("shell", "touch /data/local/tmp/ai-calls.log; setsid sh /data/local/tmp/ai-calls.sh " + only + " >/dev/null 2>&1 </dev/null & sleep 1");
  log(running() === "1" ? "call helper started on the phone" : "call helper did NOT start on the phone");
}
// The port is only a lock against two copies.
require("node:net").createServer().on("error", () => process.exit(0)).listen(47321, "127.0.0.1", () => { check(); setInterval(check, 30_000); });
