// The whole approval path on a real Postgres engine (PGlite), with a pretend Telegram.
import test from "node:test";
import assert from "node:assert/strict";
import { PGlite } from "@electric-sql/pglite";

Object.assign(process.env, { DEMO: "coaching", DATABASE_URL: "postgresql://u:p@db.test/x", VOICE_PASSWORD: "p", TELEGRAM_BOT_TOKEN: "t", TELEGRAM_SECRET: "s", OWNER_CHAT_ID: "7" });
const pg = new PGlite();
const sent = [];
let telegramUp = true;
// Neon sends and returns every value as text, and the driver converts it by type.
const asText = Object.fromEntries([16, 23, 25, 1184, 2950, 3802].map((t) => [t, (v) => v]));
const run = async ({ query, params }) => {
  const r = await pg.query(query, params, { rowMode: "array", serializers: { 3802: (v) => v }, parsers: asText });
  return { rows: r.rows, fields: r.fields.map((f) => ({ name: f.name, dataTypeID: f.dataTypeID })), rowCount: r.rows.length, command: "", rowAsArray: true };
};
globalThis.fetch = async (url, init) => {
  const body = JSON.parse(init.body);
  if (String(url).includes("telegram")) { sent.push({ method: String(url).split("/").pop(), ...body }); return Response.json({ ok: telegramUp }, { status: telegramUp ? 200 : 500 }); }
  try { return Response.json(body.queries ? { results: await Promise.all(body.queries.map(run)) } : await run(body)); }
  catch (e) { return Response.json({ message: e.message, code: e.code }, { status: 400 }); }
};
const { default: approval } = await import("./api/approval.js");
const { default: webhook } = await import("./api/telegram.js");
const { readRequest } = await import("./lib/approvals.js");
const { INSTRUCTIONS, VOICE_INSTRUCTIONS } = await import("./lib/instructions.js");

const call = async (handler, body, headers) => {
  const out = { code: 200 };
  const res = { status: (c) => ((out.code = c), res), json: (b) => ((out.body = b), res) };
  await handler({ method: "POST", headers, body }, res);
  return out;
};
const ask = (body, password = "p") => call(approval, body, { "x-voice-password": password });
const tap = (answer, id, from = 7, secret = "s") => call(webhook, { callback_query: { id: "q", from: { id: from }, data: `${answer}:${id}`, message: { message_id: 1, chat: { id: 7 } } } }, { "x-telegram-bot-api-secret-token": secret });
const want = { item: "crash-jee", quantity: 2, price: 12000, slot: "Saturday 11 am", name: "Ravi" };
const start = async () => (await ask({ request: want, caller: "+919000000001" })).body.id;
const status = async (id) => (await ask({ id })).body.status;

test("the server checks the price list and works out the total itself", () => {
  assert.equal(readRequest({ ...want, total: 1 }, "").total, 24000);
  for (const bad of [{ item: "phd" }, { quantity: 0 }, { quantity: 1.5 }, { quantity: 1e6 }, { price: -1 }, { price: 99999 }, { price: NaN }, { price: "12000" }, { slot: "Monday 3 am" }])
    assert.throws(() => readRequest({ ...want, ...bad }, ""), undefined, JSON.stringify(bad));
  assert.throws(() => readRequest(undefined, ""));
  assert.equal(readRequest(want, "1; drop table").caller, "");
});

test("yes, no, and only the first tap counts", async () => {
  const a = await start();
  const m = sent.at(-1);
  assert.match(m.text, /Ravi wants 2 × JEE crash course[^]*₹12,000 each, ₹24,000 in total[^]*DISCOUNT: list price is ₹15,000[^]*Saturday 11 am[^]*\+919000000001/);
  assert.equal(await status(a), "pending");
  await tap("a", a);
  assert.equal(await status(a), "approved");
  await tap("r", a);
  assert.equal(await status(a), "approved");
  const b = await start();
  await tap("r", b);
  assert.equal(await status(b), "rejected");
});

test("a late yes never reaches the call as approved", async () => {
  const closed = await start();
  assert.equal((await ask({ id: closed, close: true })).body.status, "expired");
  await tap("a", closed);
  assert.equal(await status(closed), "approved_late");
  assert.match(sent.at(-1).text, /too late[^]*call back/);
  const abandoned = await start(); // the page died without closing
  await pg.query("update approvals set at = now() - interval '60 seconds' where id = $1", [abandoned]);
  await tap("a", abandoned);
  assert.equal(await status(abandoned), "approved_late");
  const inTime = await start();
  await tap("a", inTime);
  assert.equal((await ask({ id: inTime, close: true })).body.status, "approved");
});

test("strangers cannot ask or approve", async () => {
  const id = await start();
  assert.equal((await ask({ id }, "wrong")).code, 401);
  assert.equal((await tap("a", id, 7, "wrong")).code, 401);
  await tap("a", id, 8); // somebody else's Telegram account
  assert.equal(await status(id), "pending");
  assert.equal((await ask({ id: "1 or 1=1" })).code, 400);
  assert.equal((await ask({ request: { ...want, item: "phd" } })).code, 400);
});

test("connecting the bot needs the service password and passes the secret on", async () => {
  Object.assign(process.env, { REPLY_SECRET: "r", VERCEL_PROJECT_PRODUCTION_URL: "demo.test" });
  const get = async (key) => { const out = { code: 200 }; const res = { status: (c) => ((out.code = c), res), json: (b) => ((out.body = b), res) }; await webhook({ method: "GET", headers: { "x-api-key": key } }, res); return out; };
  const before = sent.length;
  assert.equal((await get("p")).code, 401);
  assert.equal(sent.length, before);
  assert.equal((await get("r")).body.connected, true);
  assert.deepEqual([sent.at(-1).method, sent.at(-1).url, sent.at(-1).secret_token], ["setWebhook", "https://demo.test/api/telegram", "s"]);
});

test("if Telegram is down nothing stays open", async () => {
  telegramUp = false;
  assert.equal((await ask({ request: want })).code, 502);
  telegramUp = true;
  assert.equal((await pg.query("select status from approvals order by at desc limit 1")).rows[0].status, "expired");
});

test("the AI is given the price list and the approval rule", () => {
  assert.match(INSTRUCTIONS, /JEE crash course, 45 days: ₹15,000 per student/);
  assert.match(VOICE_INSTRUCTIONS, /until the owner approves/);
});
