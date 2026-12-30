import test from "node:test";
import assert from "node:assert/strict";
import ExcelJS from "exceljs";
import { buildWorkbook, mergeDetails, secretOk } from "./lib/leads.js";
import reply from "./api/reply.js";
import missed from "./api/missed.js";
import voice from "./api/voice.js";
import daily from "./api/daily.js";

const call = async (handler, req) => {
  const out = { code: 200 };
  const res = { status: (c) => ((out.code = c), res), json: (b) => ((out.body = b), res) };
  await handler({ method: "POST", headers: {}, ...req }, res);
  return out;
};

test("a blank answer never erases a known detail", () => {
  assert.deepEqual(mergeDetails({ name: "Asha", city: "Springfield" }, { name: "", city: "Riverton", reply: "x" }), { name: "Asha", city: "Riverton" });
});

test("secrets: unset or wrong never passes", () => {
  assert.equal(secretOk("", undefined), false);
  assert.equal(secretOk(undefined, "a"), false);
  assert.equal(secretOk("b", "a"), false);
  assert.equal(secretOk("a", "a"), true);
});

test("endpoints refuse callers without the secret", async () => {
  delete process.env.CRON_SECRET;
  process.env.REPLY_SECRET = "s";
  assert.equal((await call(reply, { body: {} })).code, 401);
  assert.equal((await call(missed, { body: {} })).code, 401);
  for (const calls of [undefined, [], [{ number: "abc", at: 1 }], [{ number: "9000000001" }]])
    assert.equal((await call(missed, { headers: { "x-api-key": "s" }, body: { calls } })).code, 400);
  assert.equal((await call(voice, { headers: { "x-voice-password": "" }, body: { sdp: "v=0", voice: "nira" } })).code, 401);
  process.env.VOICE_PASSWORD = "p";
  assert.equal((await call(voice, { headers: { "x-voice-password": "p" }, body: { sdp: "v=0", voice: "other" } })).code, 400);
  assert.equal((await call(daily, { headers: { authorization: "Bearer undefined" } })).code, 401);
  assert.equal((await call(reply, { headers: { "x-api-key": "s" }, body: {} })).code, 400);
  assert.deepEqual((await call(reply, { headers: { "x-api-key": "s" }, body: { query: { sender: "g", message: "hi", isGroup: true } } })).body, { replies: [] });
});

test("workbook opens, uses the set time zone and keeps formula-like text as text", async () => {
  const at = "2026-12-30T13:30:00Z";
  const wb = new ExcelJS.Workbook();
  await wb.xlsx.load(await buildWorkbook([{ updated_at: at, first_at: at, sender: "+91 1", details: { name: "=1+1" }, last_message: "Hi", follow_up: true }]));
  const r = wb.getWorksheet("Enquiries").getRow(2);
  assert.match(String(r.getCell(1).value), /30 Dec 2026.*13:30/);
  assert.equal(r.getCell(3).value, "=1+1");
  assert.equal(r.getCell(12).value, "Yes");
});

test("call email lists every call with its details", async () => {
  const { callEmail } = await import(new URL(import.meta.url.includes("/lib/") ? "./leads.js" : "./lib/leads.js", import.meta.url));
  const m = callEmail([{ sender: "+910000000001", last_message: "Phone call", details: { company: "ABC\nLtd", city: "Springfield" } }, { sender: "+910000000002", last_message: "Phone call", details: {} }]);
  assert.equal(m.subject, "Phone calls taken by the AI: 2 to follow up");
  assert.match(m.text, /1\. ABC Ltd\n[^]*2\. \+910000000002/);
  assert.match(m.text, /City: Springfield/);
  assert.match(m.text, /Service: not given/);
});
