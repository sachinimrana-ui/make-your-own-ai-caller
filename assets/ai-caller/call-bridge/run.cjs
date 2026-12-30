// The AI now runs on the phone alone. This only starts its call helper again after the phone has been restarted:
// plug the phone into this computer for a minute. Keep it running, or start it at sign-in.
// With more than one phone connected, set ADB_SERIAL.
const { spawnSync } = require("node:child_process");
const { appendFileSync } = require("node:fs");
const adb = (...a) => spawnSync("adb", [...(process.env.ADB_SERIAL ? ["-s", process.env.ADB_SERIAL] : []), ...a], { windowsHide: true, timeout: 20_000, encoding: "utf8" });
const log = (s) => appendFileSync(__dirname + "/run.log", `${new Date().toLocaleString()} ${s}\n`);

function check() {
  const r = adb("shell", "ps -A -o ARGS | grep -c '[i]qmc-calls.sh'; true");
  if (r.status !== 0 || r.stdout.trim() !== "0") return; // not plugged in, or already running
  for (const f of ["out/bridge.jar", "ai-calls.sh"]) if (adb("push", `${__dirname}/${f}`, "/data/local/tmp/").status !== 0) return log("copy to phone failed");
  adb("shell", "touch /data/local/tmp/ai-calls.log; setsid sh /data/local/tmp/ai-calls.sh >/dev/null 2>&1 </dev/null &");
  log("call helper started on the phone");
}
// The port is only a lock against two copies.
require("node:net").createServer().on("error", () => process.exit(0)).listen(47321, "127.0.0.1", () => { check(); setInterval(check, 30_000); });
